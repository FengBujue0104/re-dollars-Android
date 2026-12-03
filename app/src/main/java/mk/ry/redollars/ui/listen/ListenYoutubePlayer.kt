package mk.ry.redollars.ui.listen

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import mk.ry.redollars.listen.ListenYoutubeAuth
import mk.ry.redollars.listen.ListenYoutubeController
import mk.ry.redollars.listen.ListenYoutubePolicy

/**
 * Visible official YouTube IFrame host. Never composed when the setting is off
 * or the user is not listening — the WebView is not created in those cases.
 * The player is a fixed 200×200 dp window (at least 200×200 px), fully opaque
 * and on screen. Controls and diagnostics live elsewhere (interface settings).
 */
@Composable
fun ListenYoutubePlayer(
    controller: ListenYoutubeController,
    allowedToCreate: Boolean,
    watchUrl: String?,
    modifier: Modifier = Modifier,
) {
    if (!allowedToCreate) return
    val ui by controller.ui.collectAsState()
    val minSide = ListenYoutubePolicy.minSideDp(LocalDensity.current.density).dp

    Column(modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .size(minSide)
                .background(Color.Black)
                .onGloballyPositioned { controller.onHostVisibilityChanged() },
        ) {
            AndroidView(
                factory = { ctx ->
                    check(allowedToCreate) { "YouTube IFrame must not be created when the setting is off" }
                    controller.obtainWebView(ctx, allowedToCreate = true)
                        ?: error("YouTube IFrame was not created")
                },
                modifier = Modifier.fillMaxSize(),
                update = { controller.onHostVisibilityChanged() },
                onRelease = { controller.onDetached(it) },
            )
        }
        ui.error?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 0.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            )
        }
    }
    // No background playback: pause the picture and sound when the app leaves the
    // screen, and repaint + resume on return.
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
