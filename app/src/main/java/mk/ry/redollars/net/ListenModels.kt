package mk.ry.redollars.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** A user attached to a listen-together track or the listeners list. */
@Serializable
data class ListenUserDto(
    @Serializable(with = FlexLongSerializer::class) val id: Long = 0,
    val nickname: String = "",
    val avatar: String = "",
) {
    /**
     * Label used next to 点播 / 置顶. Live `addedBy` has nickname+avatar;
     * live `prioritizedBy` has been observed as `{id, nickname}` only (no
     * avatar, and no separate username field). Nickname wins; otherwise the
     * numeric id.
     */
    fun displayName(): String? {
        nickname.trim().takeIf { it.isNotBlank() }?.let { return it }
        return id.takeIf { it != 0L }?.toString()
    }
}

/**
 * One listen-together track as returned by GET /listen/state, GET /listen/history
 * and the `listen_state` WebSocket frame. Field names match the live backend.
 */
@Serializable
data class ListenTrackDto(
    @Serializable(with = FlexLongSerializer::class) val id: Long = 0,
    val source: String = "",
    val sourceId: String? = null,
    val playUrl: String = "",
    val streamUrl: String? = null,
    val title: String = "",
    val artist: String? = null,
    val cover: String? = null,
    @Serializable(with = FlexLongOrNullSerializer::class) val durationMs: Long? = null,
    val addedBy: ListenUserDto? = null,
    val prioritizedBy: ListenUserDto? = null,
    val status: String = "",
    @Serializable(with = FlexLongOrNullSerializer::class) val createdAt: Long? = null,
    @Serializable(with = FlexLongOrNullSerializer::class) val startedAt: Long? = null,
    @Serializable(with = FlexLongOrNullSerializer::class) val endedAt: Long? = null,
) {
    /**
     * URL the Android player can actually open.
     * NetEase and Bilibili tracks prefer the backend `listen-cache` copy on
     * rd.ry.mk; uploads are served from the `playUrl` (lsky.ry.mk). YouTube
     * only has a watch URL, which is not a playable audio stream. A Bilibili
     * `playUrl` is also a watch page, so it is never used as a stream.
     */
    fun playableUrl(): String? {
        if (source == SOURCE_YOUTUBE) return null
        val cached = streamUrl?.trim().orEmpty()
        if (cached.isNotEmpty()) return cached
        if (source == SOURCE_BILIBILI) return null
        val direct = playUrl.trim()
        return direct.takeIf { it.startsWith("http") }
    }

    val isYoutube: Boolean get() = source == SOURCE_YOUTUBE
    val isBilibili: Boolean get() = source == SOURCE_BILIBILI

    fun sourceLabel(): String = when (source) {
        SOURCE_NETEASE -> "网易云"
        SOURCE_YOUTUBE -> "YouTube"
        SOURCE_UPLOAD -> "上传"
        SOURCE_BILIBILI -> "B 站"
        else -> source
    }

    fun addedByLabel(): String? =
        addedBy?.displayName()?.let { "由 $it 点播" }

    fun prioritizedByLabel(): String? =
        prioritizedBy?.displayName()?.let { "由 $it 置顶" }
}

@Serializable
data class ListenPlaybackDto(
    val current: ListenTrackDto? = null,
    @Serializable(with = FlexLongSerializer::class) val startedAtMs: Long = 0,
    val queue: List<ListenTrackDto> = emptyList(),
    @Serializable(with = FlexLongSerializer::class) val serverNow: Long = 0,
)

@Serializable
data class ListenListenersDto(
    val count: Int = 0,
    val users: List<ListenUserDto> = emptyList(),
)

@Serializable
data class ListenStateResponse(
    val status: Boolean = false,
    val state: ListenPlaybackDto? = null,
    val listeners: ListenListenersDto? = null,
    val message: String? = null,
)

@Serializable
data class ListenHistoryResponse(
    val status: Boolean = false,
    val data: List<ListenTrackDto> = emptyList(),
    val message: String? = null,
)

/** Optional `event` object on a `listen_state` WebSocket frame. */
@Serializable
data class ListenStateEventDto(
    val kind: String = "",
    val by: ListenUserDto? = null,
    val track: ListenTrackDto? = null,
)

data class ListenActionResult(
    val ok: Boolean,
    val response: ListenStateResponse? = null,
    val message: String? = null,
)

/**
 * POST /api/v1/listen/tracks body for a NetEase, YouTube or Bilibili queue input.
 * [durationMs] is required for YouTube (the official-player-measured length used
 * when the server cannot read it) and omitted for NetEase and Bilibili (the
 * server downloads Bilibili audio and reads the duration itself).
 */
@Serializable
data class ListenQueueInputRequest(
    val input: String,
    val durationMs: Long? = null,
)


const val SOURCE_NETEASE = "netease"
const val SOURCE_YOUTUBE = "youtube"
const val SOURCE_UPLOAD = "upload"
const val SOURCE_BILIBILI = "bilibili"

const val LISTEN_STATUS_PLAYING = "playing"
const val LISTEN_STATUS_QUEUED = "queued"
const val LISTEN_STATUS_PLAYED = "played"
const val LISTEN_STATUS_SKIPPED = "skipped"

const val LISTEN_WHEN_NOW = "now"
const val LISTEN_WHEN_NEXT = "next"
const val LISTEN_WHEN_END = "end"

const val LISTEN_ACTION_SKIP = "skip"

/** Kinds observed on live `listen_state` frames (parser accepts any other string). */
const val LISTEN_EVENT_ADDED = "added"
const val LISTEN_EVENT_ADVANCED = "advanced"

/**
 * Shared-playback clock: position is `serverNow - startedAtMs`, then advanced
 * locally by wall-clock elapsed since the snapshot was taken.
 */
object ListenClock {
    fun positionMs(
        startedAtMs: Long,
        serverNow: Long,
        snapshotLocalMs: Long,
        atLocalMs: Long = snapshotLocalMs,
    ): Long {
        if (startedAtMs <= 0L || serverNow <= 0L) return 0L
        val estimatedServer = atLocalMs + (serverNow - snapshotLocalMs)
        return (estimatedServer - startedAtMs).coerceAtLeast(0L)
    }

    fun remainingMs(positionMs: Long, durationMs: Long?): Long? {
        if (durationMs == null || durationMs <= 0L) return null
        return (durationMs - positionMs).coerceAtLeast(0L)
    }
}

fun parseListenStateResponse(body: String): ListenStateResponse? =
    runCatching { AppJson.decodeFromString(ListenStateResponse.serializer(), body) }.getOrNull()

fun parseListenHistoryResponse(body: String): ListenHistoryResponse? =
    runCatching { AppJson.decodeFromString(ListenHistoryResponse.serializer(), body) }.getOrNull()

fun parseListenPlayback(obj: JsonObject): ListenPlaybackDto? =
    runCatching { AppJson.decodeFromJsonElement(ListenPlaybackDto.serializer(), obj) }.getOrNull()

fun parseListenListeners(obj: JsonObject): ListenListenersDto {
    val count = obj["count"]?.jsonPrimitive?.intOrNull
        ?: obj["count"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        ?: 0
    val users = obj["users"]?.let { element ->
        runCatching {
            AppJson.decodeFromJsonElement(
                kotlinx.serialization.builtins.ListSerializer(ListenUserDto.serializer()),
                element,
            )
        }.getOrNull()
    }.orEmpty()
    return ListenListenersDto(count = count, users = users)
}

fun parseListenStateEvent(obj: JsonObject?): ListenStateEventDto? {
    val raw = obj ?: return null
    return runCatching { AppJson.decodeFromJsonElement(ListenStateEventDto.serializer(), raw) }.getOrNull()
}

fun formatListenClock(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
