package mk.ry.redollars.ui.listen

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material3.Surface
import mk.ry.redollars.listen.ListenYoutubeAuth

/**
 * Full-screen Google/YouTube sign-in (experimental). Loads Google's own sign-in
 * page as-is: no injected JS, no JS bridge, no custom User-Agent. The cookies
 * land in the shared system [CookieManager] that the YouTube player WebViews
 * use. Closes itself once the WebView is back on youtube.com with a login cookie.
 * If Google rejects the embedded WebView we only say so.
 */
class YoutubeLoginActivity : ComponentActivity() {
    private var webView: WebView? = null
    private var blocked by mutableStateOf(false)
    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        val view = WebView(this).apply {
            // JavaScript is required by Google's own sign-in page; nothing of ours is injected.
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            cm.setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val scheme = request?.url?.scheme?.lowercase()
                    return scheme != "https" && scheme != "http" && scheme != "about"
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) = inspect(url)
                override fun onPageFinished(view: WebView?, url: String?) = inspect(url)
                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) = inspect(url)

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?,
                ) {
                    if (request?.isForMainFrame == true &&
                        errorResponse?.statusCode == 403 &&
                        request.url?.host == "accounts.google.com"
                    ) {
                        blocked = true
                    }
                }
            }
        }
        webView = view
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val v = webView
                    if (v != null && v.canGoBack()) v.goBack() else finish()
                }
            },
        )
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().statusBarsPadding()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "登录 YouTube（实验功能）",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(start = 8.dp).weight(1f),
                            )
                            TextButton(onClick = { finish() }) { Text("关闭") }
                        }
                        if (blocked) {
                            Text(
                                "登录被 Google 拦截，该功能无法使用。可点「关闭」，改用「在 YouTube 打开」或换网络。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.errorContainer)
                                    .padding(12.dp),
                            )
                        } else {
                            Text(
                                "这是 Google 官方登录页，App 不会读取、保存或上传你的账号密码和 Cookie。" +
                                    "登录成功回到 YouTube 后会自动关闭；若 Google 提示「此浏览器或应用可能不安全」，说明被拦截，无法使用。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                        AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().weight(1f))
                    }
                }
            }
        }
        if (savedInstanceState == null) view.loadUrl(ListenYoutubeAuth.LOGIN_URL)
        else view.restoreState(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView?.saveState(outState)
    }

    private fun inspect(url: String?) {
        if (ListenYoutubeAuth.isGoogleBlockedUrl(url)) blocked = true
        if (!done && ListenYoutubeAuth.isYoutubeContentUrl(url)) {
            CookieManager.getInstance().flush()
            if (ListenYoutubeAuth.refresh()) {
                done = true
                finish()
            }
        }
    }

    override fun onDestroy() {
        CookieManager.getInstance().flush()
        webView?.let { v ->
            (v.parent as? android.view.ViewGroup)?.removeView(v)
            v.loadUrl("about:blank")
            v.stopLoading()
            v.destroy()
        }
        webView = null
        ListenYoutubeAuth.refresh()
        super.onDestroy()
    }
}
