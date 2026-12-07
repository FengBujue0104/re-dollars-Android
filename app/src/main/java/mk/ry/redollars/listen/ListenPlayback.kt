@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package mk.ry.redollars.listen

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import mk.ry.redollars.net.Config
import mk.ry.redollars.net.ListenTrackDto
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared ExoPlayer for listen-together. Streams through the app OkHttp client so
 * rd.ry.mk / lsky.ry.mk certificate pins apply. Position is driven by the
 * repository from the server clock — the player itself is not the source of truth.
 */
@Singleton
class ListenPlayback @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val http: OkHttpClient,
) {
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var playerRef: ExoPlayer? = null
    @Volatile private var currentUrl: String? = null
    @Volatile private var currentTrackId: Long? = null
    @Volatile private var currentStartedAtMs: Long? = null
    @Volatile private var serviceWanted: Boolean = false

    // Latest room-clock anchor (position at a wall-clock instant), main thread only.
    // Used to restart a failed stream at where the room is *now*, not where it was.
    private var anchorPositionMs: Long = 0L
    private var anchorAtMs: Long = 0L
    private var currentItem: MediaItem? = null
    private var recoverAttempts: Int = 0
    private var lastRecoverAtMs: Long = 0L
    private var recoverRunnable: Runnable? = null
    /** True once the current load has actually produced sound (isPlaying seen). */
    private var audibleThisLoad: Boolean = false
    /** A re-prepare of a track the room is already deep into: stay paused until seeked to the room clock. */
    private var pendingAlign: Boolean = false
    private var pendingAlignSinceMs: Long = 0L
    /** elapsedRealtime when isPlaying last became true, null while not playing. */
    private var playingSinceMs: Long? = null
    // No-progress watchdog (main thread).
    private var lastProgressPositionMs: Long = 0L
    private var lastProgressAtMs: Long = 0L
    private var lastSeekAtMs: Long = 0L
    /** Paused from the notification / headset / lock screen. The sync tick must not undo it. */
    @Volatile var userPaused: Boolean = false
        private set
    /** Lost audio focus (another app took it). Not resumed automatically by the sync tick. */
    @Volatile private var focusLost: Boolean = false
    private var sessionPlayerRef: Player? = null

    /**
     * A direct (client-resolved) stream failed. Return true when the owner handles
     * it (falls back to another URL); the player then does not retry the same URL.
     */
    @Volatile var onDirectStreamError: ((trackId: Long, url: String) -> Boolean)? = null
    /** User pressed stop on the media notification: leave listen-together. */
    @Volatile var onUserStop: (() -> Unit)? = null

    @get:OptIn(UnstableApi::class)
    val player: ExoPlayer
        get() = playerRef ?: synchronized(this) {
            playerRef ?: createPlayer().also { playerRef = it }
        }

    /**
     * What the MediaSession (notification, headset, lock screen) talks to: user
     * transport is recorded so the 3 s sync tick never overrides a user pause, and
     * stop leaves the room instead of being silently resumed.
     */
    val sessionPlayer: Player
        get() = sessionPlayerRef ?: object : ForwardingPlayer(player) {
            override fun play() {
                userPaused = false
                focusLost = false
                super.play()
            }

            override fun pause() {
                userPaused = true
                super.pause()
            }

            override fun setPlayWhenReady(playWhenReady: Boolean) {
                userPaused = !playWhenReady
                if (playWhenReady) focusLost = false
                super.setPlayWhenReady(playWhenReady)
            }

            override fun stop() {
                val cb = onUserStop
                if (cb != null) cb() else super.stop()
            }
        }.also { sessionPlayerRef = it }

    @OptIn(UnstableApi::class)
    private fun createPlayer(): ExoPlayer {
        val normal = OkHttpDataSource.Factory(http)
            .setUserAgent(Config.USER_AGENT)
        val bilibili = OkHttpDataSource.Factory(http)
            .setUserAgent(BilibiliDirectResolver.BROWSER_UA)
            .setDefaultRequestProperties(mapOf("Referer" to BilibiliDirectPolicy.REFERER))
        val dataSource = DataSource.Factory {
            ListenRoutingDataSource(
                normal = normal.createDataSource(),
                bilibili = BoundedRangeDataSource(bilibili.createDataSource()),
            )
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs */ 15_000,
                /* maxBufferMs */ 50_000,
                /* bufferForPlaybackMs */ 1_500,
                /* bufferForPlaybackAfterRebufferMs */ 5_000,
            )
            .build()
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            // Keep CPU + Wi-Fi awake while streaming with the screen off.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .also { exo ->
                exo.playWhenReady = true
                exo.repeatMode = Player.REPEAT_MODE_OFF
                exo.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        Log.w("ListenPlayback", "player error: ${error.errorCodeName}", error)
                        val url = currentUrl
                        val trackId = currentTrackId
                        if (url != null && trackId != null &&
                            BilibiliDirectPolicy.isCdnUrl(url) &&
                            onDirectStreamError?.invoke(trackId, url) == true
                        ) {
                            // Owner switches this track to the server cache right away.
                            return
                        }
                        // A failed first load leaves ExoPlayer in IDLE, which is silent for the
                        // whole track unless somebody prepares it again.
                        scheduleRecover(RECOVER_FIRST_DELAY_MS)
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) {
                            // READY is not success: attempts reset only after stable playback.
                            recoverRunnable?.let { main.removeCallbacks(it) }
                            recoverRunnable = null
                            if (pendingAlign) alignAndPlay()
                        }
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) {
                            audibleThisLoad = true
                            if (playingSinceMs == null) playingSinceMs = android.os.SystemClock.elapsedRealtime()
                        } else {
                            playingSinceMs = null
                        }
                    }

                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        if (!playWhenReady &&
                            (
                                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
                                )
                        ) {
                            // Another app took focus / headphones unplugged: stay paused
                            // until the user resumes; the sync tick must not fight it.
                            focusLost = true
                        }
                    }
                })
            }
    }

    /**
     * Android 12+ throws ForegroundServiceStartNotAllowedException when this is
     * called from the background; never crash for it. Returns whether it is running.
     */
    fun startService(): Boolean {
        if (serviceWanted) return true
        val intent = Intent(context, ListenPlaybackService::class.java)
        return try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
            else context.startService(intent)
            serviceWanted = true
            true
        } catch (e: Exception) {
            Log.w("ListenPlayback", "cannot start playback service now", e)
            false
        }
    }

    fun stopService() {
        serviceWanted = false
        runCatching { context.stopService(Intent(context, ListenPlaybackService::class.java)) }
    }

    /** Re-joining (or tapping play in the app) is an explicit "play": clear user pause / focus loss. */
    fun resumeByUser() {
        main.post {
            userPaused = false
            focusLost = false
            val exo = playerRef ?: return@post
            if (exo.mediaItemCount > 0 && !pendingAlign) exo.playWhenReady = true
        }
    }

    /** Track id + URL currently loaded (main-thread snapshot, may be slightly stale). */
    fun loadedTrackId(): Long? = currentTrackId
    fun loadedUrl(): String? = currentUrl

    fun play(track: ListenTrackDto, url: String, positionMs: Long, startedAtMs: Long) {
        main.post {
            val exo = player
            noteAnchor(positionMs)
            val state = exo.playbackState
            val urlChanged = currentUrl != null &&
                !ListenPlaybackPolicy.isSameStream(currentUrl, url)
            val reload = ListenPlaybackPolicy.shouldReloadMedia(
                hasLoadedItem = exo.mediaItemCount > 0,
                playingTrackId = currentTrackId,
                incomingTrackId = track.id,
                urlChanged = urlChanged,
                playerStuck = ListenPlaybackPolicy.isPlayerStuck(
                    state == Player.STATE_IDLE,
                    state == Player.STATE_BUFFERING,
                    audibleThisLoad,
                ),
            )
            val sameSession = ListenPlaybackPolicy.isSamePlaySession(
                playingTrackId = currentTrackId,
                playingStartedAtMs = currentStartedAtMs,
                incomingTrackId = track.id,
                incomingStartedAtMs = startedAtMs,
            )
            if (reload) {
                val sameTrack = currentTrackId == track.id
                currentUrl = url
                currentTrackId = track.id
                currentStartedAtMs = startedAtMs
                if (!sameTrack) {
                    recoverAttempts = 0
                    lastRecoverAtMs = 0L
                    lastSeekAtMs = 0L
                }
                val metadata = MediaMetadata.Builder()
                    .setTitle(track.title.ifBlank { "一起听" })
                    .setArtist(track.artist?.takeIf { it.isNotBlank() } ?: track.addedBy?.nickname)
                    .setArtworkUri(
                        ListenPlaybackPolicy.httpUrlOrNull(track.cover)
                            ?.let { android.net.Uri.parse(it) },
                    )
                    .build()
                val item = MediaItem.Builder()
                    .setUri(url)
                    .setMediaMetadata(metadata)
                    .build()
                currentItem = item
                // Same track again (URL swap) means the room is already past the intro:
                // never let it be heard from 0.
                loadItem(exo, item, positionMs, holdUntilAligned = sameTrack)
            } else {
                currentUrl = url
                currentTrackId = track.id
                currentStartedAtMs = startedAtMs
                // Same track: never force-seek on a poll / queue WS update.
                // A new play session (same id, new startedAt) is a real skip/replay
                // and may hard-seek — decideSync will do that because the gap is large.
                applySync(exo, positionMs, forceSeek = !sameSession)
            }
        }
    }

    private fun noteAnchor(positionMs: Long) {
        anchorPositionMs = positionMs.coerceAtLeast(0L)
        anchorAtMs = android.os.SystemClock.elapsedRealtime()
    }

    private fun anchoredTargetMs(): Long =
        anchorPositionMs + (android.os.SystemClock.elapsedRealtime() - anchorAtMs).coerceAtLeast(0L)

    private fun loadItem(
        exo: ExoPlayer,
        item: MediaItem,
        positionMs: Long,
        holdUntilAligned: Boolean = false,
    ) {
        val startAt = ListenPlaybackPolicy.startPositionMs(positionMs)
        audibleThisLoad = false
        // Re-preparing a track the room is already deep into: pause until the
        // player is READY at the room position, so nothing is ever heard from 0.
        val hold = holdUntilAligned && startAt > 0L
        pendingAlign = hold
        pendingAlignSinceMs = android.os.SystemClock.elapsedRealtime()
        if (startAt <= 0L) {
            // Default start, not a seek-to-0: mid-header MP3 seeks often play silence.
            exo.setMediaItem(item)
        } else {
            exo.setMediaItem(item, startAt)
        }
        exo.prepare()
        exo.setPlaybackSpeed(ListenPlaybackPolicy.SYNC_SPEED_NORMAL)
        exo.playWhenReady = !hold && ListenPlaybackPolicy.mayAutoResume(userPaused, focusLost)
        markProgress(startAt)
    }

    private fun markProgress(positionMs: Long) {
        lastProgressPositionMs = positionMs
        lastProgressAtMs = android.os.SystemClock.elapsedRealtime()
    }

    private fun seekTo(exo: ExoPlayer, positionMs: Long) {
        exo.seekTo(positionMs)
        lastSeekAtMs = android.os.SystemClock.elapsedRealtime()
        markProgress(positionMs)
    }

    /** READY after a held re-prepare: jump to the room clock if we drifted, then play. */
    private fun alignAndPlay() {
        pendingAlign = false
        val exo = playerRef ?: return
        val target = anchoredTargetMs()
        if (target > ListenPlaybackPolicy.START_FROM_ZERO_MS &&
            kotlin.math.abs(exo.currentPosition - target) > ListenPlaybackPolicy.ALIGN_TOLERANCE_MS
        ) {
            seekTo(exo, target)
        }
        markProgress(exo.currentPosition)
        if (ListenPlaybackPolicy.mayAutoResume(userPaused, focusLost)) exo.playWhenReady = true
    }

    /** Re-open the current item at the room's current position (failed load / stuck IDLE). */
    private fun scheduleRecover(delayMs: Long) {
        recoverRunnable?.let { main.removeCallbacks(it) }
        val r = Runnable {
            recoverRunnable = null
            recoverNow()
        }
        recoverRunnable = r
        main.postDelayed(r, delayMs)
    }

    /** Re-open at the room's *current* position (held until aligned: never audible from 0). */
    private fun recoverNow() {
        val exo = playerRef ?: return
        val item = currentItem ?: return
        if (currentTrackId == null) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!ListenPlaybackPolicy.shouldRecoverPlayback(
                attempts = recoverAttempts,
                sinceLastAttemptMs = now - lastRecoverAtMs,
            )
        ) return
        recoverAttempts += 1
        lastRecoverAtMs = now
        Log.w("ListenPlayback", "recovering stream, attempt=$recoverAttempts")
        loadItem(exo, item, anchoredTargetMs(), holdUntilAligned = true)
    }

    fun syncTo(positionMs: Long) {
        main.post {
            val exo = playerRef ?: return@post
            if (exo.mediaItemCount == 0) return@post
            applySync(exo, positionMs, forceSeek = false)
        }
    }

    private fun applySync(exo: ExoPlayer, positionMs: Long, forceSeek: Boolean) {
        val target = positionMs.coerceAtLeast(0L)
        noteAnchor(target)
        val now = android.os.SystemClock.elapsedRealtime()
        if (ListenPlaybackPolicy.shouldResetRecoverAttempts(playingSinceMs, now)) {
            recoverAttempts = 0
        }
        if (exo.playbackState == Player.STATE_IDLE && exo.mediaItemCount > 0) {
            // Silent forever otherwise: a failed first load never retries by itself.
            recoverNow()
            return
        }
        // No-progress watchdog: playWhenReady but the position has not moved (endless
        // BUFFERING, a stalled socket, READY-but-silent). Reload at the room position.
        val position = exo.currentPosition
        if (ListenPlaybackPolicy.madeProgress(lastProgressPositionMs, position)) {
            markProgress(position)
        } else {
            val expects = ListenPlaybackPolicy.expectsProgress(
                hasItem = exo.mediaItemCount > 0,
                playWhenReady = exo.playWhenReady,
                userPaused = userPaused,
                focusLost = focusLost,
                suppressed = exo.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                pendingAlign = pendingAlign,
                ended = exo.playbackState == Player.STATE_ENDED,
                idle = exo.playbackState == Player.STATE_IDLE,
            )
            if (!expects) {
                markProgress(position)
            } else if (ListenPlaybackPolicy.isStalled(true, lastProgressAtMs, now)) {
                Log.w("ListenPlayback", "watchdog: no progress at $position for ${now - lastProgressAtMs}ms")
                markProgress(position)
                recoverNow()
                return
            }
        }
        if (pendingAlign) {
            // Held re-prepare still loading: do not force play; give up holding after a while.
            val waited = android.os.SystemClock.elapsedRealtime() - pendingAlignSinceMs
            if (waited < ListenPlaybackPolicy.ALIGN_HOLD_MAX_MS) return
            alignAndPlay()
        }
        if (exo.playbackState == Player.STATE_ENDED) {
            val dur = exo.duration
            // target <= opening window would rewind to ~0: a bogus clock, not a truncated file.
            if (dur != C.TIME_UNSET &&
                target > ListenPlaybackPolicy.START_FROM_ZERO_MS &&
                target + ListenPlaybackPolicy.ENDED_EARLY_SLACK_MS < dur
            ) {
                seekTo(exo, target)
            }
        }
        val buffering = exo.playbackState == Player.STATE_BUFFERING || exo.isLoading
        // Never blindly force-seek: a new session still goes through decideSync
        // so the opening window cannot be skipped, and buffering is respected.
        val decision = ListenPlaybackPolicy.decideSync(
            playerPositionMs = exo.currentPosition,
            targetPositionMs = target,
            currentSpeed = exo.playbackParameters.speed,
            buffering = buffering,
            preferSeek = forceSeek,
            sinceLastSeekMs = now - lastSeekAtMs,
        )
        when (decision.action) {
            ListenPlaybackPolicy.SyncAction.HOLD -> setSpeedIfNeeded(exo, decision.playbackSpeed)
            ListenPlaybackPolicy.SyncAction.NUDGE -> setSpeedIfNeeded(exo, decision.playbackSpeed)
            ListenPlaybackPolicy.SyncAction.SEEK -> {
                setSpeedIfNeeded(exo, ListenPlaybackPolicy.SYNC_SPEED_NORMAL)
                if (ListenPlaybackPolicy.isSuspiciousRewind(exo.currentPosition, target, forceSeek)) {
                    // Same play session, clock suddenly says "opening" while we are deep in
                    // the song: a bad snapshot, not a replay. Never rewind to the intro.
                    Log.w("ListenPlayback", "ignoring rewind to $target from ${exo.currentPosition}")
                } else {
                    seekTo(exo, target)
                }
            }
        }
        // Only undo a pause we did not ask for; never a user pause or focus loss.
        if (!exo.playWhenReady && ListenPlaybackPolicy.mayAutoResume(userPaused, focusLost)) {
            exo.playWhenReady = true
        }
    }

    private fun setSpeedIfNeeded(exo: ExoPlayer, speed: Float) {
        if (kotlin.math.abs(exo.playbackParameters.speed - speed) < 0.01f) return
        exo.playbackParameters = PlaybackParameters(speed)
    }

    fun pauseLocal() {
        main.post { playerRef?.playWhenReady = false }
    }

    fun stop() {
        main.post {
            currentUrl = null
            currentTrackId = null
            currentStartedAtMs = null
            currentItem = null
            pendingAlign = false
            audibleThisLoad = false
            playingSinceMs = null
            focusLost = false
            recoverAttempts = 0
            recoverRunnable?.let { main.removeCallbacks(it) }
            recoverRunnable = null
            playerRef?.setPlaybackSpeed(ListenPlaybackPolicy.SYNC_SPEED_NORMAL)
            playerRef?.stop()
            playerRef?.clearMediaItems()
        }
    }

    fun currentPositionMs(): Long = playerRef?.currentPosition ?: 0L

    fun release() {
        main.post {
            playerRef?.release()
            playerRef = null
            currentItem = null
            recoverRunnable?.let { main.removeCallbacks(it) }
            recoverRunnable = null
            currentUrl = null
            currentTrackId = null
            currentStartedAtMs = null
            serviceWanted = false
        }
    }

    private companion object {
        const val RECOVER_FIRST_DELAY_MS = 1_000L
    }
}
