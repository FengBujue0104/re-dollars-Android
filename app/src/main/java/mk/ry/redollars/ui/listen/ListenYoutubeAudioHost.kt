package mk.ry.redollars.ui.listen

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import mk.ry.redollars.listen.ListenYoutubeAuth
import mk.ry.redollars.listen.ListenYoutubeController
import mk.ry.redollars.listen.ListenYoutubePolicy

/**
 * Audio-only host for the official YouTube IFrame.
 *
 * Listen-together uses the official embed as the sound source only. The WebView
 * is laid out as a 1 dp sliver: it takes no space, shows nothing and cannot be
 * tapped. The page inside it keeps a fixed 640×360 CSS px player
 * ([mk.ry.redollars.listen.ListenYoutubeEmbed]), so the official player still
 * believes it is full size. The only visible part is a one-line error when the
 * embed refuses to play.
 *
 * Never composed when the setting is off or the user is not listening — the
 * WebView is not created in those cases.
 */
@Composable
fun ListenYoutubeAudioHost(
    controller: ListenYoutubeController,
    allowedToCreate: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!allowedToCreate) return
    val ui by controller.ui.collectAsState()

    Column(modifier) {
        AndroidView(
            factory = { ctx ->
                check(allowedToCreate) { "YouTube IFrame must not be created when the setting is off" }
                controller.obtainWebView(ctx, allowedToCreate = true)
                    ?: error("YouTube IFrame was not created")
            },
            modifier = Modifier.size(ListenYoutubePolicy.AUDIO_HOST_SIDE_DP.dp),
            update = { controller.onHostVisibilityChanged() },
            onRelease = { controller.onDetached(it) },
        )
        ui.error?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 0.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
            )
        }
    }
    // No background playback: pause the sound when the app leaves the screen and
    // resume on return.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> controller.onHostStopped()
                Lifecycle.Event.ON_START -> controller.onHostStarted()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/** "登录 YouTube" / "退出 YouTube 登录" — used in interface settings. */
@Composable
fun YoutubeLoginButtons(loggedIn: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Row(modifier) {
        if (!loggedIn) {
            TextButton(
                onClick = {
                    context.startActivity(Intent(context, YoutubeLoginActivity::class.java))
                },
            ) { Text("登录 YouTube") }
        } else {
            TextButton(onClick = { ListenYoutubeAuth.logout() }) { Text("退出 YouTube 登录") }
        }
    }
}
