package mk.ry.redollars.listen

import mk.ry.redollars.net.ListenTrackDto
import mk.ry.redollars.net.SOURCE_BILIBILI

/**
 * Helpers for Bilibili listen-together tracks.
 *
 * The backend downloads the audio and exposes a `listen-cache` `streamUrl`
 * before the track is queued. The Android client must not call Bilibili
 * playurl APIs or extract a direct stream; it only recognises user input
 * so the queue form can show a wait message and use a longer HTTP timeout.
 */
object ListenBilibiliPolicy {
    /** Server OpenAPI says the queue request takes ~10s; leave comfortable headroom. */
    const val QUEUE_TIMEOUT_MS = 90_000L
    const val QUEUE_WAIT_MESSAGE = "正在解析 B 站音频，约需 10 秒"

    private val BARE_BVID = Regex("""^BV[0-9A-Za-z]{10}$""", RegexOption.IGNORE_CASE)
    /** Observed live `sourceId` shape: `{BVid}_p{part}`. */
    private val SOURCE_ID = Regex(
        """^(BV[0-9A-Za-z]{10})(?:_p(\d+))?$""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * True when [input] looks like a Bilibili video URL, b23.tv short link, or
     * a bare BV id — the three forms documented by the live OpenAPI. This is
     * only a UI/timeout hint; the raw string is still posted as `input`.
     */
    fun looksLikeQueueInput(input: String): Boolean {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return false
        if (BARE_BVID.matches(trimmed)) return true
        val lower = trimmed.lowercase()
        return lower.contains("bilibili.com") || lower.contains("b23.tv")
    }

    /**
     * Page URL for "在 B 站打开". Prefers the server's `playUrl` when it is an
     * http(s) link; otherwise rebuilds a canonical watch URL from the observed
     * `sourceId` form `{BVid}_p{N}`. Returns null if neither field can be used.
     */
    fun watchUrl(track: ListenTrackDto): String? {
        if (!track.isBilibili) return null
        val play = track.playUrl.trim()
        if (play.startsWith("http://") || play.startsWith("https://")) return play
        return watchUrlFromSourceId(track.sourceId)
    }

    fun watchUrlFromSourceId(sourceId: String?): String? {
        val match = SOURCE_ID.matchEntire(sourceId?.trim().orEmpty()) ?: return null
        val bvid = match.groupValues[1]
        val part = match.groupValues[2].ifBlank { "1" }
        return "https://www.bilibili.com/video/$bvid/?p=$part"
    }
}
