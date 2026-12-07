@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package mk.ry.redollars.listen

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure helpers for "B站直连优先": the client resolves the audio-only DASH track
 * itself (public `x/player/pagelist` + non-WBI `x/player/playurl?fnval=16`, no
 * login, no cookie, no signing key) and streams it from the B站 CDN.
 *
 * The CDN only answers bounded `Range: bytes=a-b` requests that carry a
 * `Referer: https://www.bilibili.com/` header (open-ended ranges, no range and
 * HEAD are all 403), so the stream goes through [BoundedRangeDataSource].
 */
object BilibiliDirectPolicy {
    const val REFERER = "https://www.bilibili.com/"
    const val PAGELIST_URL = "https://api.bilibili.com/x/player/pagelist"
    const val PLAYURL_URL = "https://api.bilibili.com/x/player/playurl"
    /** 1 MiB per request: well inside what the CDN accepts, ~80 s of 30232 audio. */
    const val CHUNK_BYTES = 1L shl 20
    /** Treat a resolved URL as expired this long before its `deadline`. */
    const val EXPIRY_MARGIN_MS = 5 * 60_000L
    /** Fallback lifetime when the URL carries no `deadline` (observed ~2 h). */
    const val DEFAULT_LIFETIME_MS = 60 * 60_000L
    const val RESOLVE_TIMEOUT_MS = 5_000L
    /** AAC-LC ~100-120 kbps (what the server caches), then 192k, then HE-AAC 64k. */
    val AUDIO_PREFERENCE = listOf(30232, 30280, 30216)

    private val SOURCE_ID = Regex("^(BV[0-9A-Za-z]{10})(?:_p(\\d+))?$")

    data class SourceRef(val bvid: String, val page: Int)

    /** `BV1xx411c7mD_p2` → (BV1xx411c7mD, 2). Page defaults to 1. */
    fun parseSourceId(sourceId: String?): SourceRef? {
        val m = SOURCE_ID.matchEntire(sourceId?.trim() ?: return null) ?: return null
        val page = m.groupValues[2].toIntOrNull()?.takeIf { it >= 1 } ?: 1
        return SourceRef(m.groupValues[1], page)
    }

    /** cid of page [page] from a `x/player/pagelist` body; falls back to the first page. */
    fun pickCid(pagelistBody: String, page: Int): Long? {
        val root = runCatching { Json.parseToJsonElement(pagelistBody).jsonObject }.getOrNull() ?: return null
        if (root["code"]?.jsonPrimitive?.intOrNull != 0) return null
        val pages = (root["data"] as? JsonArray) ?: return null
        val objects = pages.mapNotNull { it as? JsonObject }
        val match = objects.firstOrNull { it["page"]?.jsonPrimitive?.intOrNull == page }
            ?: objects.firstOrNull()
        return match?.get("cid")?.jsonPrimitive?.longOrNull
    }

    /** Best audio-only https URL from a `x/player/playurl?fnval=16` body (base or backup). */
    fun pickAudioUrls(playurlBody: String): List<String> {
        val root = runCatching { Json.parseToJsonElement(playurlBody).jsonObject }.getOrNull() ?: return emptyList()
        if (root["code"]?.jsonPrimitive?.intOrNull != 0) return emptyList()
        val audio = runCatching {
            root["data"]!!.jsonObject["dash"]!!.jsonObject["audio"]!!.jsonArray
        }.getOrNull() ?: return emptyList()
        val tracks = audio.mapNotNull { it as? JsonObject }
        if (tracks.isEmpty()) return emptyList()
        fun id(o: JsonObject) = o["id"]?.jsonPrimitive?.intOrNull ?: -1
        val chosen = AUDIO_PREFERENCE.firstNotNullOfOrNull { want -> tracks.firstOrNull { id(it) == want } }
            ?: tracks.maxByOrNull { it["bandwidth"]?.jsonPrimitive?.longOrNull ?: 0L }
            ?: return emptyList()
        val urls = mutableListOf<String>()
        fun add(v: String?) {
            // https only: the app never opens a cleartext stream.
            if (v != null && v.startsWith("https://") && v !in urls) urls += v
        }
        add((chosen["baseUrl"] ?: chosen["base_url"])?.jsonPrimitive?.contentOrNull)
        ((chosen["backupUrl"] ?: chosen["backup_url"]) as? JsonArray)?.forEach {
            add(it.jsonPrimitive.contentOrNull)
        }
        return urls
    }

    /** `deadline` query parameter (unix seconds) → epoch ms, or null. */
    fun deadlineMs(url: String): Long? =
        Regex("[?&]deadline=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000L)

    fun expiresAtMs(url: String, nowEpochMs: Long): Long =
        deadlineMs(url) ?: (nowEpochMs + DEFAULT_LIFETIME_MS)

    fun isFresh(expiresAtEpochMs: Long, nowEpochMs: Long): Boolean =
        nowEpochMs < expiresAtEpochMs - EXPIRY_MARGIN_MS

    /** B站 video CDN hosts that need Referer + bounded ranges. */
    fun isCdnUrl(url: String?): Boolean {
        if (url == null || !url.startsWith("https://")) return false
        val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase() ?: return false
        return host.endsWith(".bilivideo.com") || host.endsWith(".bilivideo.cn") ||
            (host.startsWith("upos-") && host.endsWith(".akamaized.net")) ||
            host.endsWith(".mcdn.bilivideo.cn")
    }

    /**
     * Length of the next bounded request starting at [position].
     * [requestedEnd] is the exclusive end the caller asked for (or null for "to EOF"),
     * [totalLength] the file size once known from `Content-Range`.
     * Returns 0 when there is nothing left.
     */
    fun nextChunkLength(position: Long, requestedEnd: Long?, totalLength: Long?, chunk: Long = CHUNK_BYTES): Long {
        var len = chunk
        if (requestedEnd != null) len = minOf(len, requestedEnd - position)
        if (totalLength != null) len = minOf(len, totalLength - position)
        return len.coerceAtLeast(0L)
    }

    /** Total size from `Content-Range: bytes 0-1048575/3612345`, null when unknown ("*"). */
    fun totalFromContentRange(header: String?): Long? =
        header?.substringAfterLast('/', "")?.trim()?.toLongOrNull()?.takeIf { it > 0L }
}

/**
 * Resolves B站 audio URLs on the client. Results are cached per sourceId until
 * shortly before their `deadline`; tracks whose direct stream failed are remembered
 * so the player goes straight to the server cache for the rest of that track.
 */
@Singleton
class BilibiliDirectResolver @Inject constructor(
    private val http: OkHttpClient,
) {
    data class Resolved(val urls: List<String>, val expiresAtEpochMs: Long) {
        val url: String get() = urls.first()
    }

    private val cache = ConcurrentHashMap<String, Resolved>()
    private val failedTracks = ConcurrentHashMap.newKeySet<Long>()

    fun cached(sourceId: String?): Resolved? {
        val key = sourceId ?: return null
        val hit = cache[key] ?: return null
        return hit.takeIf { BilibiliDirectPolicy.isFresh(it.expiresAtEpochMs, System.currentTimeMillis()) }
    }

    fun invalidate(sourceId: String?) {
        sourceId?.let { cache.remove(it) }
    }

    fun hasFailed(trackId: Long): Boolean = trackId in failedTracks

    fun markFailed(trackId: Long) {
        failedTracks += trackId
        if (failedTracks.size > 200) failedTracks.clear()
    }

    fun isExpired(url: String): Boolean =
        !BilibiliDirectPolicy.isFresh(
            BilibiliDirectPolicy.expiresAtMs(url, Long.MAX_VALUE / 2),
            System.currentTimeMillis(),
        )

    /** null = could not resolve (caller falls back to the server cache). */
    suspend fun resolve(sourceId: String?): Resolved? {
        cached(sourceId)?.let { return it }
        val ref = BilibiliDirectPolicy.parseSourceId(sourceId) ?: return null
        val started = SystemClock.elapsedRealtime()
        val result = withTimeoutOrNull(BilibiliDirectPolicy.RESOLVE_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val pages = get("${BilibiliDirectPolicy.PAGELIST_URL}?bvid=${ref.bvid}") ?: return@runCatching null
                    val cid = BilibiliDirectPolicy.pickCid(pages, ref.page) ?: return@runCatching null
                    val play = get(
                        "${BilibiliDirectPolicy.PLAYURL_URL}?bvid=${ref.bvid}&cid=$cid&fnval=16&fnver=0&fourk=0",
                    ) ?: return@runCatching null
                    val urls = BilibiliDirectPolicy.pickAudioUrls(play)
                    if (urls.isEmpty()) null
                    else Resolved(urls, BilibiliDirectPolicy.expiresAtMs(urls.first(), System.currentTimeMillis()))
                }.onFailure { Log.w(TAG, "resolve failed", it) }.getOrNull()
            }
        }
        Log.i(TAG, "resolve ${ref.bvid} p${ref.page}: ${if (result != null) "ok" else "fail"} in ${SystemClock.elapsedRealtime() - started}ms")
        if (result != null) cache[sourceId!!] = result
        if (cache.size > 64) cache.entries.removeIf { !BilibiliDirectPolicy.isFresh(it.value.expiresAtEpochMs, System.currentTimeMillis()) }
        return result
    }

    private fun get(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .header("Referer", BilibiliDirectPolicy.REFERER)
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            return response.body?.string()
        }
    }

    companion object {
        private const val TAG = "BiliDirect"
        /**
         * Desktop browser UA for both the API and the CDN: the playurl URLs are
         * issued for the web player and some CDN nodes (e.g. *-cosov.bilivideo.com)
         * answer 403 to a mobile-browser UA (checked 2026-12-06).
         */
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}

/**
 * Framework-free core of [BoundedRangeDataSource]: turns one logical read from
 * [open]'s position into consecutive bounded `bytes=a-b` requests of at most
 * [chunkBytes], learning the total size from the first `Content-Range`.
 */
class BoundedRangeReader(
    private val io: ChunkIo,
    private val chunkBytes: Long = BilibiliDirectPolicy.CHUNK_BYTES,
) {
    interface ChunkIo {
        /** Open bytes [position, position + length). Returns the `Content-Range` header, if any. */
        fun open(position: Long, length: Long): String?
        /** Like DataSource.read: bytes read, or -1 at the end of this chunk. */
        fun read(buffer: ByteArray, offset: Int, length: Int): Int
        fun close()
    }

    var position = 0L
        private set
    var totalLength: Long? = null
        private set
    private var requestedEnd: Long? = null
    private var chunkOpen = false

    /** Returns the number of bytes this read will produce, or null if unknown. */
    fun open(position: Long, length: Long?): Long? {
        this.position = position
        requestedEnd = length?.let { position + it }
        totalLength = null
        openChunk()
        return length ?: totalLength?.let { it - position }
    }

    private fun openChunk(): Boolean {
        val len = BilibiliDirectPolicy.nextChunkLength(position, requestedEnd, totalLength, chunkBytes)
        if (len <= 0L) return false
        val contentRange = io.open(position, len)
        chunkOpen = true
        if (totalLength == null) totalLength = BilibiliDirectPolicy.totalFromContentRange(contentRange)
        return true
    }

    /** -1 at the end of the requested range / file. */
    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            if (!chunkOpen) return -1
            val read = io.read(buffer, offset, length)
            if (read >= 0) {
                position += read
                return read
            }
            io.close()
            chunkOpen = false
            // Unknown size: cannot tell where the file ends, stop here.
            if (totalLength == null) return -1
            if (!openChunk()) return -1
        }
    }

    fun close() {
        chunkOpen = false
        io.close()
    }
}

/** Media3 adapter over [BoundedRangeReader] (Referer comes from the upstream factory). */
class BoundedRangeDataSource(
    private val upstream: HttpDataSource,
    chunkBytes: Long = BilibiliDirectPolicy.CHUNK_BYTES,
) : DataSource {
    private var spec: DataSpec? = null
    private val reader = BoundedRangeReader(
        object : BoundedRangeReader.ChunkIo {
            override fun open(position: Long, length: Long): String? {
                val base = spec ?: error("not opened")
                upstream.open(base.buildUpon().setPosition(position).setLength(length).build())
                return upstream.responseHeaders.entries
                    .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
                    ?.value?.firstOrNull()
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val r = upstream.read(buffer, offset, length)
                return if (r == C.RESULT_END_OF_INPUT) -1 else r
            }

            override fun close() = upstream.close()
        },
        chunkBytes,
    )

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        val length = dataSpec.length.takeIf { it != C.LENGTH_UNSET.toLong() }
        return reader.open(dataSpec.position, length) ?: C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val r = reader.read(buffer, offset, length)
        return if (r < 0) C.RESULT_END_OF_INPUT else r
    }

    override fun getUri(): Uri? = upstream.uri ?: spec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        reader.close()
        spec = null
    }
}

/** Plain OkHttp for everything, [BoundedRangeDataSource] + Referer for B站 CDN URLs. */
class ListenRoutingDataSource(
    private val normal: DataSource,
    private val bilibili: DataSource,
) : DataSource {
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        normal.addTransferListener(transferListener)
        bilibili.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val target = if (BilibiliDirectPolicy.isCdnUrl(dataSpec.uri.toString())) bilibili else normal
        active = target
        return target.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            active?.close()
        } finally {
            active = null
        }
    }
}
