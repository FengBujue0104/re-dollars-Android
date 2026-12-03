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
                /* bufferForPlaybackMs */ 2_500,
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
            val reload = ListenPlaybackPolicy.shouldReloadMedia(
                hasLoadedItem = exo.mediaItemCount > 0,
                playingTrackId = currentTrackId,
                incomingTrackId = track.id,
            )
            val sameSession = ListenPlaybackPolicy.isSamePlaySession(
                playingTrackId = currentTrackId,
                playingStartedAtMs = currentStartedAtMs,
                incomingTrackId = track.id,
                incomingStartedAtMs = startedAtMs,
            )
            if (reload) {
                currentUrl = url
                currentTrackId = track.id
                currentStartedAtMs = startedAtMs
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
                val startAt = ListenPlaybackPolicy.startPositionMs(positionMs)
                if (startAt <= 0L) {
                    // Default start, not a seek-to-0: mid-header MP3 seeks often play silence.
                    exo.setMediaItem(item)
                } else {
                    exo.setMediaItem(item, startAt)
                }
                exo.prepare()
                exo.setPlaybackSpeed(ListenPlaybackPolicy.SYNC_SPEED_NORMAL)
                exo.playWhenReady = true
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

    fun syncTo(positionMs: Long) {
        main.post {
            val exo = playerRef ?: return@post
            if (exo.mediaItemCount == 0) return@post
            applySync(exo, positionMs, forceSeek = false)
        }
    }

    private fun applySync(exo: ExoPlayer, positionMs: Long, forceSeek: Boolean) {
        val target = positionMs.coerceAtLeast(0L)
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
                exo.seekTo(target)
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
            currentUrl = null
            currentTrackId = null
            currentStartedAtMs = null
            serviceWanted = false
        }
    }
}
