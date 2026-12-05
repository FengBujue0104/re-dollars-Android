package mk.ry.redollars.listen

import mk.ry.redollars.net.ListenQueueInputRequest
import mk.ry.redollars.net.ListenTrackDto

/**
 * Decision helpers for official YouTube IFrame playback in listen-together.
 *
 * Playback is audio-only: the official embed is still the untouched official
 * player (identity = this app's `Referer`), but the app never shows its picture,
 * so the host is a 1 dp sliver ([AUDIO_HOST_SIDE_DP]) instead of a 200×200
 * window. [shouldCreatePlayer] is the only way a playback WebView is created.
 *
 * [minSideDp] / [canAutoplay] / [visibleFraction] belong to the queue duration
 * meter, which still needs a visibly on-screen ≥200×200 embed because it reads
 * `getDuration()` from the official player.
 */
object ListenYoutubePolicy {
    const val MIN_VIEWPORT_PX = 200
    const val MIN_VISIBLE_FRACTION = 0.5f
    /** Side of the invisible audio host in dp. No picture is shown. */
    const val AUDIO_HOST_SIDE_DP = 1f
    /** HTTPS origin used as the IFrame `origin` and WebView base URL / Referer: this app's own id. */
    val IFRAME_ORIGIN: String get() = ListenYoutubeEmbed.appOrigin
    const val MEASURE_TIMEOUT_MS = 20_000L

    // ---- IFrame sync (1.6.5) ----
    // The IFrame player only has discrete rates and every seek/rate change can
    // re-buffer, so YouTube tracks are *not* chased with rate nudges. We only
    // seek on a large drift, and never twice within the cooldown.
    const val YT_SEEK_THRESHOLD_MS = 4_000L
    const val YT_SEEK_BUFFERING_THRESHOLD_MS = 10_000L
    const val YT_SEEK_COOLDOWN_MS = 12_000L

    const val YT_STATE_UNSTARTED = -1
    const val YT_STATE_ENDED = 0
    const val YT_STATE_PLAYING = 1
    const val YT_STATE_PAUSED = 2
    const val YT_STATE_BUFFERING = 3
    const val YT_STATE_CUED = 5

    data class YoutubeSyncDecision(val seek: Boolean, val driftMs: Long, val reason: String)

    /**
     * Decide whether to seek the IFrame player. [driftMs] is player − target
     * (positive = player is ahead). Never changes the playback rate.
     */
    fun decideYoutubeSync(
        playerMs: Long,
        targetMs: Long,
        playerState: Int,
        nowMs: Long,
        lastSeekAtMs: Long,
    ): YoutubeSyncDecision {
        val drift = playerMs - targetMs
        if (playerState != YT_STATE_PLAYING && playerState != YT_STATE_BUFFERING) {
            return YoutubeSyncDecision(false, drift, "播放器未在播放，不对时")
        }
        if (lastSeekAtMs > 0L && nowMs - lastSeekAtMs < YT_SEEK_COOLDOWN_MS) {
            return YoutubeSyncDecision(false, drift, "seek 冷却中")
        }
        val threshold = if (playerState == YT_STATE_BUFFERING) YT_SEEK_BUFFERING_THRESHOLD_MS else YT_SEEK_THRESHOLD_MS
        if (kotlin.math.abs(drift) > threshold) {
            return YoutubeSyncDecision(true, drift, "偏差超过 ${threshold / 1000}s，对时 seek")
        }
        return YoutubeSyncDecision(false, drift, "偏差在容忍范围内")
    }

    /** First alignment after the player is ready; null = just play from the start. */
    fun initialSeekMs(targetMs: Long): Long? =
        if (targetMs <= ListenPlaybackPolicy.START_FROM_ZERO_MS) null else targetMs

    fun playerStateLabel(state: Int?): String = when (state) {
        null -> "未就绪"
        YT_STATE_UNSTARTED -> "未开始"
        YT_STATE_ENDED -> "已结束"
        YT_STATE_PLAYING -> "播放中"
        YT_STATE_PAUSED -> "已暂停"
        YT_STATE_BUFFERING -> "缓冲中"
        YT_STATE_CUED -> "已就绪"
        else -> "状态$state"
    }

    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val NETEASE_HINT = Regex(
        """(?:music\.163\.com|163cn\.tv|y\.music\.163\.com|music\.126\.net)""",
        RegexOption.IGNORE_CASE,
    )
    private val ID_IN_URL = Regex(
        """(?:v=|/embed/|/shorts/|/live/|/v/|youtu\.be/)([A-Za-z0-9_-]{11})""",
    )

    fun videoId(sourceId: String?, playUrl: String): String? {
        sourceId?.trim()?.takeIf { VIDEO_ID.matches(it) }?.let { return it }
        val url = playUrl.trim()
        if (url.isEmpty()) return null
        return ID_IN_URL.find(url)?.groupValues?.getOrNull(1)
    }

    fun videoId(track: ListenTrackDto): String? =
        if (track.isYoutube) videoId(track.sourceId, track.playUrl) else null

    /**
     * Video id if this queue input is a YouTube URL or 11-character id.
     * NetEase links, Bilibili links/BV ids, and numeric song ids return null
     * so those paths are posted as `input` only.
     */
    fun videoIdFromQueueInput(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        if (NETEASE_HINT.containsMatchIn(trimmed)) return null
        if (ListenBilibiliPolicy.looksLikeQueueInput(trimmed)) return null
        if (trimmed.all { it.isDigit() }) return null
        return videoId(trimmed.takeIf { VIDEO_ID.matches(it) }, trimmed)
    }

    fun watchUrl(videoId: String, rawInput: String = ""): String {
        val trimmed = rawInput.trim()
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        return "https://www.youtube.com/watch?v=$videoId"
    }

    fun durationMsFromPlayerSeconds(seconds: Double): Long? {
        if (seconds.isNaN() || seconds.isInfinite() || seconds <= 0.0) return null
        return (seconds * 1000.0).toLong().takeIf { it > 0L }
    }

    sealed class QueueSubmitDecision {
        data class Submit(val request: ListenQueueInputRequest) : QueueSubmitDecision()
        data class Reject(val message: String) : QueueSubmitDecision()
    }

    /**
     * YouTube queue posts must include a browser-measured [durationMs].
     * Without it the request is not sent. NetEase still posts only [input].
     */
    fun decideQueueSubmit(input: String, durationMs: Long?): QueueSubmitDecision {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) {
            return QueueSubmitDecision.Reject("请输入网易云、YouTube 或 B 站链接")
        }
        val videoId = videoIdFromQueueInput(trimmed)
        if (videoId == null) {
            return QueueSubmitDecision.Submit(ListenQueueInputRequest(trimmed, durationMs = null))
        }
        if (durationMs == null || durationMs <= 0L) {
            return QueueSubmitDecision.Reject(
                "无法获取视频时长。请保持官方播放器在屏幕上可见后重试，或打开 YouTube 链接。",
            )
        }
        return QueueSubmitDecision.Submit(ListenQueueInputRequest(trimmed, durationMs))
    }

    /**
     * The playback WebView may exist only when the user opted in, is in the
     * listen-together room, and the current track is a resolvable YouTube id.
     * It no longer depends on the mini bar or the sheet: the sound must keep
     * going while the bar is hidden and while the sheet opens or closes.
     */
    fun shouldCreatePlayer(
        settingEnabled: Boolean,
        listening: Boolean,
        isYoutube: Boolean,
        videoId: String?,
    ): Boolean = settingEnabled && listening && isYoutube && !videoId.isNullOrBlank()

    /**
     * Smallest side length in dp that is still at least [MIN_VIEWPORT_PX] pixels
     * (YouTube's published minimum) and at least 200.dp on typical densities.
     */
    fun minSideDp(density: Float): Float {
        val safeDensity = density.coerceAtLeast(0.01f)
        val dpForMinPixels = MIN_VIEWPORT_PX / safeDensity
        return maxOf(200f, dpForMinPixels)
    }

    fun isViewportLargeEnough(widthPx: Int, heightPx: Int): Boolean =
        widthPx >= MIN_VIEWPORT_PX && heightPx >= MIN_VIEWPORT_PX

    fun visibleFraction(
        viewWidthPx: Int,
        viewHeightPx: Int,
        visibleWidthPx: Int,
        visibleHeightPx: Int,
    ): Float {
        if (viewWidthPx <= 0 || viewHeightPx <= 0) return 0f
        val visible = visibleWidthPx.coerceAtLeast(0).toLong() * visibleHeightPx.coerceAtLeast(0)
        val total = viewWidthPx.toLong() * viewHeightPx
        if (total <= 0L) return 0f
        return (visible.toDouble() / total.toDouble()).coerceIn(0.0, 1.0).toFloat()
    }

    /** Autoplay is allowed only when the visible IFrame is large enough and mostly on screen. */
    fun canAutoplay(visibleFraction: Float, widthPx: Int, heightPx: Int): Boolean =
        isViewportLargeEnough(widthPx, heightPx) && visibleFraction > MIN_VISIBLE_FRACTION

    /**
     * Player `onError` codes (https://developers.google.com/youtube/iframe_api_reference#Events):
     * 2 invalid parameter, 5 HTML5 player error, 100 not found / private,
     * 101 and 150 the owner does not allow embedded playback, 153 missing
     * Referer / client identity. 152 is not in the reference page; YouTube's embed
     * page reports it as EMBEDDER_IDENTITY_DENIED (the page claimed to be youtube.com).
     * The code is always shown so reports can be matched to it.
     */
    fun errorMessage(code: Int): String = when (code) {
        2 -> "YouTube 播放参数无效（错误 2）。"
        5 -> "YouTube 嵌入播放器出错（错误 5）。"
        100 -> "找不到这个 YouTube 视频，可能已被删除或设为私享（错误 100）。"
        101 -> "YouTube 不允许在 App 内嵌入播放这个视频（错误 101）：多半是视频所有者禁止嵌入，可点「在 YouTube 打开」。"
        150 -> "YouTube 暂时无法在 App 内播放这个视频（错误 150）：可能是 YouTube 的机器人验证（当前网络或设备被要求登录确认），" +
            "也可能是视频所有者禁止嵌入。可以试试在下方「登录 YouTube」，或换一个网络；也可点「在 YouTube 打开」。"
        152 -> "YouTube 拒绝了本应用的嵌入请求（错误 152，来源标识被拒绝）。"
        153 -> "YouTube 没有收到本应用的来源标识 Referer（错误 153）。"
        else -> "无法在 App 内播放这个 YouTube 视频（错误 $code）。"
    }

    /** One-line message shown under the player. Longer explanations stay in [errorMessage] for the duration meter. */
    fun compactErrorMessage(code: Int): String = when (code) {
        150 -> "播放失败（错误 150），可在界面设置登录 YouTube"
        else -> "播放失败（错误 $code）"
    }
}
