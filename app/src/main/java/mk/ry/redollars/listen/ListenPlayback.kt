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
import androidx.media3.common.Player
import android.util.Log
import androidx.media3.common.util.UnstableApi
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

    @get:OptIn(UnstableApi::class)
    val player: ExoPlayer
        get() = playerRef ?: synchronized(this) {
            playerRef ?: createPlayer().also { playerRef = it }
        }

    @OptIn(UnstableApi::class)
    private fun createPlayer(): ExoPlayer {
        val dataSource = OkHttpDataSource.Factory(http)
            .setUserAgent(Config.USER_AGENT)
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
            .build()
            .also { exo ->
                exo.playWhenReady = true
                exo.repeatMode = Player.REPEAT_MODE_OFF
                exo.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        Log.w("ListenPlayback", "player error: ${error.errorCodeName}", error)
                        // A failed first load leaves ExoPlayer in IDLE, which is silent for the
                        // whole track unless somebody prepares it again.
                        scheduleRecover(RECOVER_FIRST_DELAY_MS)
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) {
                            recoverAttempts = 0
                            recoverRunnable?.let { main.removeCallbacks(it) }
                            recoverRunnable = null
                            if (pendingAlign) alignAndPlay()
                        }
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) audibleThisLoad = true
                    }
                })
            }
    }

    fun startService() {
        if (serviceWanted) return
        serviceWanted = true
        val intent = Intent(context, ListenPlaybackService::class.java)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
        else context.startService(intent)
    }

    fun stopService() {
        serviceWanted = false
        context.stopService(Intent(context, ListenPlaybackService::class.java))
    }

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
        exo.playWhenReady = !hold
    }

    /** READY after a held re-prepare: jump to the room clock if we drifted, then play. */
    private fun alignAndPlay() {
        pendingAlign = false
        val exo = playerRef ?: return
        val target = anchoredTargetMs()
        if (target > ListenPlaybackPolicy.START_FROM_ZERO_MS &&
            kotlin.math.abs(exo.currentPosition - target) > ListenPlaybackPolicy.ALIGN_TOLERANCE_MS
        ) {
            exo.seekTo(target)
        }
        exo.playWhenReady = true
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
        if (exo.playbackState == Player.STATE_IDLE && exo.mediaItemCount > 0) {
            // Silent forever otherwise: a failed first load never retries by itself.
            recoverNow()
            return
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
                exo.seekTo(target)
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
                    exo.seekTo(target)
                }
            }
        }
        if (!exo.playWhenReady) {
            exo.playWhenReady = true
            exo.play()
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
