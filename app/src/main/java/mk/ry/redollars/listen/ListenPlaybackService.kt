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
import android.os.Bundle
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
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
                    .buildUpon()
                    .add(STOP_COMMAND)
                    .build()
                val playerCommands = Player.Commands.Builder()
                    .add(Player.COMMAND_PLAY_PAUSE)
                    .add(Player.COMMAND_STOP)
                    .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
                    .add(Player.COMMAND_GET_METADATA)
                    .build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(sessionCommands)
                    .setAvailablePlayerCommands(playerCommands)
                    .setMediaButtonPreferences(listOf(stopButton()))
                    .build()
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle,
            ): ListenableFuture<SessionResult> {
                if (customCommand.customAction == STOP_ACTION) {
                    // Notification "stop" means leave listen-together, not "pause until the next sync tick".
                    listen.setListening(false)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                return super.onCustomCommand(session, controller, customCommand, args)
            }
        }
        // sessionPlayer records user pause/stop so the sync loop never overrides them.
        session = MediaSession.Builder(this, playback.sessionPlayer)
            .setCallback(callback)
            .setMediaButtonPreferences(listOf(stopButton()))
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

    private fun stopButton(): CommandButton =
        CommandButton.Builder(CommandButton.ICON_STOP)
            .setDisplayName("退出一起听")
            .setSessionCommand(STOP_COMMAND)
            .build()

    companion object {
        const val STOP_ACTION = "mk.ry.redollars.listen.STOP"
        val STOP_COMMAND = SessionCommand(STOP_ACTION, Bundle.EMPTY)
        const val CHANNEL_ID = "listen_together"
        /** Same id Media3's DefaultMediaNotificationProvider uses, so it can replace us. */
        const val NOTIFICATION_ID = 1001
    }
}
