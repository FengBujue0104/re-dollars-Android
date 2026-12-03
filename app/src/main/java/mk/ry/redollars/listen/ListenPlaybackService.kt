@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package mk.ry.redollars.listen

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dagger.hilt.android.AndroidEntryPoint
import mk.ry.redollars.MainActivity
import javax.inject.Inject

/**
 * Foreground media session for listen-together, so playback can continue when the
 * chat is backgrounded and a compact now-playing notification appears.
 *
 * [android.content.Context.startForegroundService] must be followed by
 * [android.app.Service.startForeground] within a few seconds or the system
 * kills the whole process (ForegroundServiceDidNotStartInTimeException).
 * Media3 only posts its session notification once the player has a timeline,
 * so this service always posts a placeholder in [onCreate] / [onStartCommand]
 * first. Media3 then replaces notification id [NOTIFICATION_ID] when ready.
 */
@AndroidEntryPoint
class ListenPlaybackService : MediaSessionService() {

    @Inject lateinit var playback: ListenPlayback
    @Inject lateinit var listen: ListenRepository

    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        startForegroundPlaceholder()
        val launch = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val callback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
            ): MediaSession.ConnectionResult {
                val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                val playerCommands = Player.Commands.Builder()
                    .add(Player.COMMAND_PLAY_PAUSE)
                    .add(Player.COMMAND_STOP)
                    .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
                    .add(Player.COMMAND_GET_METADATA)
                    .build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(sessionCommands)
                    .setAvailablePlayerCommands(playerCommands)
                    .build()
            }
        }
        session = MediaSession.Builder(this, playback.player)
            .setCallback(callback)
            .setSessionActivity(launch)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundPlaceholder()
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep playing if the user is still in the listen-together room.
        if (!listen.isListening) {
            playback.stop()
            stopSelf()
        }
    }

    private fun startForegroundPlaceholder() {
        if (Build.VERSION.SDK_INT < 26) return
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("一起听")
            .setContentText("正在同步播放")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSilent(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "一起听",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { setShowBadge(false) },
        )
    }

    companion object {
        const val CHANNEL_ID = "listen_together"
        /** Same id Media3's DefaultMediaNotificationProvider uses, so it can replace us. */
        const val NOTIFICATION_ID = 1001
    }
}
