package mk.ry.redollars.ui.video

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Immersive fullscreen viewer for chat video clips (inline messages, media wall,
 * composer previews). A dedicated activity (configChanges handles rotation) so that
 * switching to landscape never recreates MainActivity and its Bangumi WebView, and
 * the orientation/system bars are restored automatically when it finishes.
 */
@OptIn(UnstableApi::class)
class VideoPlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private var loading by mutableStateOf(true)
    private var error by mutableStateOf<String?>(null)
    private var videoLandscape by mutableStateOf(false)
    private var forcedLandscape by mutableStateOf(false)
    private lateinit var url: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        url = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (!url.startsWith("http://") && !url.startsWith("https://")) { finish(); return }
        forcedLandscape = savedInstanceState?.getBoolean(KEY_FORCED) ?: false

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        hideSystemBars()

        val p = buildPlayer(savedInstanceState?.getLong(KEY_POS) ?: 0L)
        player = p
        Log.i(TAG, "open $url cached=${VideoCache.cachedBytes(this, url)}B total=${VideoCache.cachedBytes(this)}B")

        setContent {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AndroidView(
                    modifier = Modifier.fillMaxSize().align(Alignment.Center),
                    factory = { c ->
                        PlayerView(c).apply {
                            this.player = p
                            useController = true
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { hideSystemBars() })
                        }
                    },
                )
                if (loading && error == null) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
                }
                error?.let { msg ->
                    Column(
                        Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(msg, color = Color.White, textAlign = TextAlign.Center)
                        TextButton(onClick = { openExternally() }) { Text("用浏览器打开", color = Color.White) }
                    }
                }
                Row(Modifier.align(Alignment.TopEnd).padding(12.dp)) {
                    if (VideoDisplayPolicy.showRotateButton(videoLandscape, forcedLandscape)) {
                        IconButton(onClick = ::toggleOrientation) {
                            Icon(
                                Icons.Default.ScreenRotation,
                                contentDescription = if (forcedLandscape) "退出横屏" else "横屏全屏",
                                tint = Color.White,
                            )
                        }
                    }
                    IconButton(onClick = { finish() }) {
                        Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color.White)
                    }
                }
            }
        }
    }

    private fun buildPlayer(startPos: Long): ExoPlayer {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                VideoDisplayPolicy.MIN_BUFFER_MS,
                VideoDisplayPolicy.MAX_BUFFER_MS,
                VideoDisplayPolicy.BUFFER_FOR_PLAYBACK_MS,
                VideoDisplayPolicy.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
            )
            .setBackBuffer(VideoDisplayPolicy.BACK_BUFFER_MS, true)
            .build()
        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(VideoCache.dataSourceFactory(this)))
            .setLoadControl(loadControl)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(url))
                if (startPos > 0) seekTo(startPos)
                playWhenReady = true
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        loading = state == Player.STATE_BUFFERING
                        Log.i(TAG, "state=$state pos=$currentPosition buffered=$bufferedPosition cached=${VideoCache.cachedBytes(this@VideoPlayerActivity, url)}B")
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        videoLandscape = VideoDisplayPolicy.isLandscape(
                            videoSize.width, videoSize.height, 0, videoSize.pixelWidthHeightRatio,
                        )
                        Log.i(TAG, "videoSize=${videoSize.width}x${videoSize.height} landscape=$videoLandscape")
                    }

                    override fun onPlayerError(e: PlaybackException) {
                        loading = false
                        error = "播放失败：${e.errorCodeName} (${e.errorCode})"
                    }
                })
                prepare()
            }
    }

    private fun toggleOrientation() {
        forcedLandscape = VideoDisplayPolicy.toggle(forcedLandscape) == VideoDisplayPolicy.Orientation.LANDSCAPE
        requestedOrientation = if (forcedLandscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun openExternally() {
        runCatching {
            startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_FORCED, forcedLandscape)
        player?.let { outState.putLong(KEY_POS, it.currentPosition) }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "RDVideo"
        private const val EXTRA_URL = "url"
        private const val KEY_FORCED = "forced_landscape"
        private const val KEY_POS = "pos"

        fun start(context: Context, url: String) {
            val i = Intent(context, VideoPlayerActivity::class.java).putExtra(EXTRA_URL, url)
            if (context !is android.app.Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        }
    }
}
