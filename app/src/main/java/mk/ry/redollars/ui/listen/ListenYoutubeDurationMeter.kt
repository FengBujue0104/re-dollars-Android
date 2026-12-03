package mk.ry.redollars.ui.listen

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import mk.ry.redollars.listen.ListenYoutubeEmbed
import mk.ry.redollars.listen.ListenYoutubePolicy

/**
 * A temporary, official, visible YouTube IFrame used only to read [YT.Player.getDuration]
 * before queueing a track. It never autoplays, and is destroyed as soon as a
 * duration is known or the attempt fails.
 */
@Composable
fun ListenYoutubeDurationMeter(
    videoId: String,
    watchUrl: String?,
    onMeasured: (Long) -> Unit,
    onFailed: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val probe = remember(videoId) { YoutubeDurationProbe(videoId) }
    var message by remember(videoId) { mutableStateOf("正在用官方播放器读取视频时长，请保持画面在屏幕上可见（至少 200×200 像素）。不会自动出声。") }
    val density = LocalDensity.current
    val minSide = ListenYoutubePolicy.minSideDp(density.density).dp
    val context = LocalContext.current

    DisposableEffect(probe) {
        probe.onMeasured = onMeasured
        probe.onFailed = { err ->
            message = err
            onFailed(err)
        }
        probe.onHint = { message = it }
        onDispose { probe.destroy() }
    }

    Column(modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AndroidView(
            factory = { ctx -> probe.attach(ctx) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minSide, max = minSide)
                .padding(top = 8.dp)
                .background(MaterialTheme.colorScheme.surfaceDim)
                .onGloballyPositioned { probe.onVisibilityMaybeChanged() },
            update = { probe.onVisibilityMaybeChanged() },
            onRelease = { /* destroyed in DisposableEffect */ },
        )
        Row {
            TextButton(onClick = onCancel) { Text("取消") }
            Spacer(Modifier.width(4.dp))
            if (!watchUrl.isNullOrBlank()) {
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(watchUrl)))
                        }
                    },
                ) { Text("在 YouTube 打开") }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private class YoutubeDurationProbe(private val videoId: String) {
    private val main = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var finished = false
    private var ready = false
    private var timeout: Runnable? = null
    var onMeasured: ((Long) -> Unit)? = null
    var onFailed: ((String) -> Unit)? = null
    var onHint: ((String) -> Unit)? = null

    private val networkError = "无法访问 YouTube。请检查网络后重试，或点「在 YouTube 打开」。"

    fun attach(context: android.content.Context): WebView {
        webView?.let { return it }
        val view = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // Do not autoplay: we only need getDuration() after onReady.
            settings.mediaPlaybackRequiresUserGesture = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            val cookies = android.webkit.CookieManager.getInstance()
            cookies.setAcceptCookie(true)
            cookies.setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(Bridge(), "Redollars")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    if (request?.isForMainFrame != true) return false
                    val u = request.url?.toString() ?: return false
                    return !u.startsWith(ListenYoutubePolicy.IFRAME_ORIGIN) &&
                        !u.contains("youtube.com/embed") &&
                        !u.contains("youtube-nocookie.com/embed") &&
                        !u.startsWith("javascript:") &&
                        !u.startsWith("about:") &&
                        !u.startsWith("data:")
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?,
                ) {
                    if (request?.isForMainFrame == true) fail(networkError)
                }
            }
            webChromeClient = WebChromeClient()
        }
        if (mk.ry.redollars.BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        webView = view
        val html = ListenYoutubeEmbed.html(videoId, ListenYoutubeEmbed.Mode.MEASURE)
        view.loadDataWithBaseURL(
            ListenYoutubeEmbed.baseUrl(),
            html,
            "text/html",
            "UTF-8",
            null,
        )
        val timedOut = Runnable {
            fail("读取 YouTube 时长超时。请保持播放器可见后重试，或点「在 YouTube 打开」。")
        }
        timeout = timedOut
        main.postDelayed(timedOut, ListenYoutubePolicy.MEASURE_TIMEOUT_MS)
        return view
    }

    fun onVisibilityMaybeChanged() {
        if (ready) requestDuration()
    }

    fun destroy() {
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
        finished = true
        val view = webView
        webView = null
        if (view != null) {
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.removeJavascriptInterface("Redollars")
            view.loadUrl("about:blank")
            view.stopLoading()
            view.destroy()
        }
    }

    private fun requestDuration() {
        val view = webView ?: return
        if (finished || !isViewportVisible(view)) {
            if (!finished && !isViewportVisible(view)) {
                onHint?.invoke("请让测量用播放器保持在屏幕上可见（可见面积超过一半，且不小于 200×200 像素）。")
            }
            return
        }
        view.evaluateJavascript(
            "(function(){try{return String(player && player.getDuration ? player.getDuration() : 0)}catch(e){return '0'}})()",
        ) { raw ->
            val seconds = raw?.trim()?.removeSurrounding("\"")?.toDoubleOrNull() ?: return@evaluateJavascript
            val ms = ListenYoutubePolicy.durationMsFromPlayerSeconds(seconds)
            if (ms != null) succeed(ms)
        }
    }

    private fun isViewportVisible(view: WebView): Boolean {
        val rect = Rect()
        val shown = view.isShown && view.getGlobalVisibleRect(rect)
        val visW = if (shown) rect.width() else 0
        val visH = if (shown) rect.height() else 0
        val fraction = ListenYoutubePolicy.visibleFraction(view.width, view.height, visW, visH)
        return ListenYoutubePolicy.canAutoplay(fraction, view.width, view.height)
    }

    private fun succeed(durationMs: Long) {
        if (finished) return
        finished = true
        timeout?.let { main.removeCallbacks(it) }
        onMeasured?.invoke(durationMs)
    }

    private fun fail(message: String) {
        if (finished) return
        finished = true
        timeout?.let { main.removeCallbacks(it) }
        onFailed?.invoke(message)
    }

    @Keep
    inner class Bridge {
        @JavascriptInterface
        fun onReady() {
            main.post {
                ready = true
                requestDuration()
            }
        }

        @JavascriptInterface
        fun onDuration(seconds: Double) {
            main.post {
                val ms = ListenYoutubePolicy.durationMsFromPlayerSeconds(seconds) ?: return@post
                if (!isViewportVisible(webView ?: return@post)) {
                    onHint?.invoke("请让测量用播放器保持在屏幕上可见后再读取时长。")
                    return@post
                }
                succeed(ms)
            }
        }

        @JavascriptInterface
        fun onDiag(info: String) {
            android.util.Log.i("ListenYoutube", "meter page origin: $info")
        }

        @JavascriptInterface
        fun onError(code: Int) {
            android.util.Log.w("ListenYoutube", "meter onError=$code id=$videoId")
            main.post { fail(ListenYoutubePolicy.errorMessage(code) + " 也可点「在 YouTube 打开」。") }
        }
    }
}
