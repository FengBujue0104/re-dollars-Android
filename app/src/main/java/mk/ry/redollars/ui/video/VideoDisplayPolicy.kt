package mk.ry.redollars.ui.video

/**
 * Pure decisions for the fullscreen video viewer (unit-tested; no Android types).
 *
 * The viewer always lays the PlayerView out full-screen with RESIZE_MODE_FIT, so the
 * picture keeps the clip's real aspect ratio: a portrait clip fills the screen height,
 * a landscape clip fills the width (and the whole screen after rotating).
 */
object VideoDisplayPolicy {

    /** Orientation request for the viewer activity. */
    enum class Orientation { FOLLOW_SYSTEM, LANDSCAPE }

    /** Display aspect (width / height) after applying rotation and the pixel aspect
     *  ratio. Null while the size is unknown. */
    fun displayAspect(width: Int, height: Int, rotationDegrees: Int = 0, pixelRatio: Float = 1f): Float? {
        if (width <= 0 || height <= 0) return null
        val pr = if (pixelRatio > 0f) pixelRatio else 1f
        var w = width * pr
        var h = height.toFloat()
        if (((rotationDegrees % 360) + 360) % 180 == 90) { val t = w; w = h; h = t }
        return w / h
    }

    /** True for clips wider than tall (square counts as not landscape). */
    fun isLandscape(width: Int, height: Int, rotationDegrees: Int = 0, pixelRatio: Float = 1f): Boolean =
        (displayAspect(width, height, rotationDegrees, pixelRatio) ?: 0f) > 1.05f

    /** The rotate button is offered for landscape clips (to go landscape-fullscreen)
     *  and whenever the viewer is currently forced to landscape (to come back). */
    fun showRotateButton(videoLandscape: Boolean, forcedLandscape: Boolean): Boolean =
        videoLandscape || forcedLandscape

    /** What tapping the rotate button requests. */
    fun toggle(forcedLandscape: Boolean): Orientation =
        if (forcedLandscape) Orientation.FOLLOW_SYSTEM else Orientation.LANDSCAPE

    /** Disk cache budget: 384 MB, shrunk to a tenth of the free space on tight
     *  devices but never below 64 MB. */
    fun cacheBytes(freeBytes: Long): Long {
        val max = 384L * 1024 * 1024
        val min = 64L * 1024 * 1024
        if (freeBytes <= 0L) return min
        return (freeBytes / 10).coerceIn(min, max)
    }

    // Buffer policy. Chat clips are phone originals (e.g. 1080p HEVC at ~22 Mbps),
    // so on a slow link playback catches up with the download. Start after 2.5 s of
    // media, but after a stall wait for 6 s so we don't spin again a second later, and
    // keep loading up to 120 s ahead (the whole of a typical clip) instead of the
    // default 50 s; 30 s of back buffer makes short seeks/replays instant.
    const val MIN_BUFFER_MS = 30_000
    const val MAX_BUFFER_MS = 120_000
    const val BUFFER_FOR_PLAYBACK_MS = 2_500
    const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 6_000
    const val BACK_BUFFER_MS = 30_000
}
