package mk.ry.redollars.listen

import mk.ry.redollars.net.ListenClock
import mk.ry.redollars.net.ListenPlaybackDto
import mk.ry.redollars.net.ListenTrackDto

/**
 * Pure decision helpers for listen-together playback and the mini bar.
 * Kept off the Android framework so unit tests can pin down the idle-crash paths:
 * foreground-service start, near-end refresh storms, and progress NaN/overflow.
 */
object ListenPlaybackPolicy {
    const val NEAR_END_THRESHOLD_MS = 2_500L
    const val NEAR_END_GRACE_MS = 400L
    /** Minimum wait when the track has already ended, so we do not refresh every 400ms. */
    const val ENDED_REFRESH_BACKOFF_MS = 5_000L

    /**
     * Clock-correction dead zone (inclusive). Drift at or below this is left alone
     * if we are already playing at 1x — a hard seek here is what made 1.5.2
     * "occasionally hitch".
     */
    const val SYNC_HOLD_ENTER_MS = 800L
    /** Stop a speed nudge once we have closed to this (hysteresis, avoids tug-of-war). */
    const val SYNC_HOLD_EXIT_MS = 250L
    /** Above this, a hard seek is used; between enter and this, only the playback rate is nudged. */
    const val SYNC_SEEK_MS = 4_000L
    /** While buffering, allow even larger drift before seeking (seeking discards the buffer). */
    const val SYNC_SEEK_WHILE_BUFFERING_MS = 10_000L
    const val SYNC_NUDGE_FAST = 1.06f
    const val SYNC_NUDGE_SLOW = 0.94f
    const val SYNC_SPEED_NORMAL = 1.0f
    /**
     * Official positions in this window start at 0 rather than seeking into the
     * first frames. MP3/NetEase/listen-cache often cannot land a mid-header seek,
     * which sounds like "the beginning has no audio".
     */
    const val START_FROM_ZERO_MS = 2_500L
    /**
     * After starting from 0, do not hard-seek over the intro if the server clock
     * is only this far ahead (buffering / focus delay). Play the intro instead.
     */
    const val OPENING_GRACE_MS = 8_000L

    /**
     * Determinate progress in `[0, 1]`. Never returns NaN or Infinity — Material
     * indicators and semantics can mis-behave on those values if the clock or
     * duration is missing, zero, or a huge Long that overflows float division.
     */
    fun progressFraction(positionMs: Long, durationMs: Long?): Float {
        if (durationMs == null || durationMs <= 0L) return 0f
        if (positionMs <= 0L) return 0f
        val raw = positionMs.toDouble() / durationMs.toDouble()
        if (!raw.isFinite()) return 0f
        return raw.coerceIn(0.0, 1.0).toFloat()
    }

    /**
     * Whether the local ExoPlayer can actually open and play this snapshot.
     * YouTube (no audio stream), missing URLs, and already-ended tracks must
     * not trigger [android.content.Context.startForegroundService].
     */
    fun canPlayLocally(track: ListenTrackDto?, positionMs: Long): Boolean {
        if (track == null) return false
        val url = track.playableUrl() ?: return false
        if (url.isBlank()) return false
        val duration = track.durationMs
        if (duration != null && duration > 0L && positionMs >= duration) return false
        return true
    }

    /** Start the media foreground service only when we are in the room and can play. */
    fun shouldStartForegroundService(listening: Boolean, canPlay: Boolean): Boolean =
        listening && canPlay

    /**
     * Delay before a near-end state refresh, or null if we are not close enough
     * to the end to bother. When remaining is already 0, use [ENDED_REFRESH_BACKOFF_MS]
     * instead of 400ms so a stuck "current" track cannot spin a tight loop.
     */
    fun endRefreshWaitMs(remainingMs: Long?): Long? {
        if (remainingMs == null) return null
        if (remainingMs > NEAR_END_THRESHOLD_MS) return null
        val wait = remainingMs.coerceAtLeast(0L) + NEAR_END_GRACE_MS
        return if (remainingMs <= 0L) wait.coerceAtLeast(ENDED_REFRESH_BACKOFF_MS) else wait
    }

    data class EndRefreshKey(val trackId: Long, val startedAtMs: Long)

    /**
     * Whether a new near-end refresh job should be launched.
     * The same (track, startedAt) key is only allowed one pending or recently
     * finished job — later calls are ignored until the key changes or the
     * backoff window elapses after an ended track.
     */
    fun shouldScheduleEndRefresh(
        key: EndRefreshKey,
        remainingMs: Long?,
        pendingKey: EndRefreshKey?,
        pendingJobActive: Boolean,
        lastFinishedKey: EndRefreshKey?,
        lastFinishedAtMs: Long,
        nowMs: Long,
    ): Boolean {
        val wait = endRefreshWaitMs(remainingMs) ?: return false
        if (pendingJobActive && pendingKey == key) return false
        if (lastFinishedKey == key && remainingMs != null && remainingMs <= 0L &&
            nowMs - lastFinishedAtMs < wait
        ) {
            return false
        }
        return true
    }

    /** Cover / artwork URLs that are safe to hand to Coil or Media3's bitmap loader. */
    fun httpUrlOrNull(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            else -> null
        }
    }

    fun positionAndRemaining(
        startedAtMs: Long,
        serverNow: Long,
        snapshotLocalMs: Long,
        atLocalMs: Long,
        durationMs: Long?,
    ): Pair<Long, Long?> {
        val position = ListenClock.positionMs(startedAtMs, serverNow, snapshotLocalMs, atLocalMs)
        return position to ListenClock.remainingMs(position, durationMs)
    }

    enum class SyncAction { HOLD, NUDGE, SEEK }

    data class SyncDecision(
        val action: SyncAction,
        val playbackSpeed: Float = SYNC_SPEED_NORMAL,
    )

    /**
     * How to correct [playerPositionMs] toward the server-clock [targetPositionMs].
     * [drift] is target - player: positive means the local player is behind.
     *
     * - Small error: do nothing (dead zone).
     * - Medium error: temporarily change playback speed so the gap closes smoothly.
     * - Large error, or a new play session: hard seek.
     * - Buffering: prefer not to seek, which would throw away what has been fetched.
     * - Opening window: never seek into or over the intro; start from 0 and only nudge.
     * @param preferSeek a new play session (skip/replay) may seek, but not in the intro.
     */
    fun decideSync(
        playerPositionMs: Long,
        targetPositionMs: Long,
        currentSpeed: Float = SYNC_SPEED_NORMAL,
        buffering: Boolean = false,
        preferSeek: Boolean = false,
    ): SyncDecision {
        val drift = targetPositionMs - playerPositionMs
        val abs = kotlin.math.abs(drift)
        val nudging = currentSpeed > 1.01f || currentSpeed < 0.99f
        if (abs <= SYNC_HOLD_EXIT_MS || (abs <= SYNC_HOLD_ENTER_MS && !nudging)) {
            return SyncDecision(SyncAction.HOLD, SYNC_SPEED_NORMAL)
        }
        val inOpeningWindow = shouldStartFromBeginning(targetPositionMs) ||
            (
                playerPositionMs <= START_FROM_ZERO_MS &&
                    targetPositionMs <= START_FROM_ZERO_MS + OPENING_GRACE_MS
                )
        if (inOpeningWindow) {
            // Stay on the intro. Catch up with a gentle rate change at most.
            val speed = if (drift > 0L) SYNC_NUDGE_FAST else SYNC_SPEED_NORMAL
            return SyncDecision(SyncAction.NUDGE, speed)
        }
        if (abs <= SYNC_SEEK_MS) {
            val speed = if (drift > 0L) SYNC_NUDGE_FAST else SYNC_NUDGE_SLOW
            return SyncDecision(SyncAction.NUDGE, speed)
        }
        if (buffering && abs <= SYNC_SEEK_WHILE_BUFFERING_MS) {
            val speed = if (drift > 0L) SYNC_NUDGE_FAST else SYNC_SPEED_NORMAL
            return SyncDecision(SyncAction.NUDGE, speed)
        }
        if (preferSeek) {
            return SyncDecision(SyncAction.SEEK, SYNC_SPEED_NORMAL)
        }
        return SyncDecision(SyncAction.SEEK, SYNC_SPEED_NORMAL)
    }

    /** Start at 0 when the official clock is still in the opening window. */
    fun shouldStartFromBeginning(targetPositionMs: Long): Boolean =
        targetPositionMs <= START_FROM_ZERO_MS

    fun startPositionMs(targetPositionMs: Long): Long =
        if (shouldStartFromBeginning(targetPositionMs)) 0L else targetPositionMs.coerceAtLeast(0L)

    /**
     * Same official play-out (id + startedAt). Queue-only WS/poll updates must
     * not be treated as a new session.
     */
    fun isSamePlaySession(
        playingTrackId: Long?,
        playingStartedAtMs: Long?,
        incomingTrackId: Long,
        incomingStartedAtMs: Long,
    ): Boolean =
        playingTrackId != null &&
            playingTrackId == incomingTrackId &&
            playingStartedAtMs != null &&
            playingStartedAtMs == incomingStartedAtMs

    /**
     * Whether ExoPlayer should call setMediaItem / prepare / re-buffer.
     * A new URL for the same track (e.g. listen-cache appearing after playUrl)
     * is not a reload — switching mid-song is an audible interruption.
     */
    fun shouldReloadMedia(
        hasLoadedItem: Boolean,
        playingTrackId: Long?,
        incomingTrackId: Long,
        urlChanged: Boolean = false,
        playerStuck: Boolean = false,
    ): Boolean {
        if (!hasLoadedItem || playingTrackId == null) return true
        if (playingTrackId != incomingTrackId) return true
        // Same track, new URL (e.g. listen-cache appeared after the first URL):
        // only swap when nothing is audible yet (failed load / still buffering the
        // opening). A healthy stream is never interrupted mid-song.
        return urlChanged && playerStuck
    }

    /**
     * A snapshot of the track we are already playing that lacks the clock
     * (serverNow / startedAtMs = 0) would make [mk.ry.redollars.net.ListenClock.positionMs]
     * return 0 — "start of the song". Keep the previous clock for the same track instead.
     * Returns the snapshot to store and the local time its clock refers to.
     */
    fun mergeClock(
        previous: ListenPlaybackDto?,
        previousClockLocalAt: Long,
        incoming: ListenPlaybackDto,
        nowLocalMs: Long,
    ): Pair<ListenPlaybackDto, Long> {
        val sameTrack = previous?.current?.id != null &&
            previous.current?.id == incoming.current?.id
        val missingClock = incoming.serverNow <= 0L || incoming.startedAtMs <= 0L
        if (!sameTrack || !missingClock || previous == null ||
            previous.serverNow <= 0L || previous.startedAtMs <= 0L
        ) {
            return incoming to nowLocalMs
        }
        return incoming.copy(
            startedAtMs = previous.startedAtMs,
            serverNow = previous.serverNow,
        ) to previousClockLocalAt
    }

    /** Held re-prepare: only seek on READY if further than this from the room clock. */
    const val ALIGN_TOLERANCE_MS = 1_000L
    /** Held re-prepare: stop waiting for READY after this long and just play. */
    const val ALIGN_HOLD_MAX_MS = 10_000L

    /**
     * "Stuck" = nothing audible is lost by swapping the stream: failed/IDLE, or still
     * buffering the very first load. A re-buffer in the middle of a song that already
     * made sound is NOT stuck (swapping then replays from the intro).
     */
    fun isPlayerStuck(idle: Boolean, buffering: Boolean, audibleThisLoad: Boolean): Boolean =
        idle || (buffering && !audibleThisLoad)

    /** Same stream ignoring query string / fragment (signatures, cache-busters). */
    fun isSameStream(a: String?, b: String?): Boolean {
        if (a == null || b == null) return a == b
        fun key(u: String) = u.trim().substringBefore('#').substringBefore('?')
        return key(a) == key(b)
    }

    /**
     * A SEEK back into the opening window while the player is far past it, without a
     * new play session, can only come from a bad clock snapshot (missing serverNow /
     * startedAt). It would replay the intro, so it must be ignored.
     */
    fun isSuspiciousRewind(playerPositionMs: Long, targetPositionMs: Long, newSession: Boolean): Boolean =
        !newSession &&
            targetPositionMs <= START_FROM_ZERO_MS &&
            playerPositionMs > START_FROM_ZERO_MS + OPENING_GRACE_MS

    /** Max consecutive re-opens of a stream that failed to load (reset when it reaches READY). */
    const val RECOVER_MAX_ATTEMPTS = 8
    const val RECOVER_MIN_INTERVAL_MS = 2_000L
    /** ExoPlayer ENDED this much before the room clock says the track ends = truncated stream. */
    const val ENDED_EARLY_SLACK_MS = 3_000L

    fun shouldRecoverPlayback(attempts: Int, sinceLastAttemptMs: Long): Boolean =
        attempts < RECOVER_MAX_ATTEMPTS && sinceLastAttemptMs >= RECOVER_MIN_INTERVAL_MS
}
