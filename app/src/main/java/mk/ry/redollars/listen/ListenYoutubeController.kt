package mk.ry.redollars.listen

import android.annotation.SuppressLint
import android.content.Context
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
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

data class ListenYoutubeUi(
    val videoId: String? = null,
    val prepared: Boolean = false,
    val error: String? = null,
    val errorCode: Int? = null,
)

/**
 * Owns at most one official YouTube IFrame (system WebView + IFrame Player API).
 * The WebView is created only when [ListenYoutubePolicy.shouldCreatePlayer] is
 * true. It is an audio source for listen-together: the host is a 1 dp sliver, no
 * picture is shown, and playback starts as soon as the player is ready while the
 * app is on screen.
 */
@Singleton
class ListenYoutubeController @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
) {
    private val main = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var attachedContext: Context? = null
    private var wantedId: String? = null
    private var loadedId: String? = null
    private var targetPositionMs: Long = 0L
    private var playerReady: Boolean = false
    private var buffering: Boolean = false
    private var playerState: Int = ListenYoutubePolicy.YT_STATE_UNSTARTED
    /** App is on screen (ON_START..ON_STOP). The sound is paused while this is false. */
    private var hostForeground: Boolean = true
    /** First alignment (seek to the room clock) done for the loaded video. */
    private var aligned: Boolean = false
    private var lastSeekAtMs: Long = 0L
    private var seekCount: Int = 0
    private var lastPlayCallAtMs: Long = 0L
    private var visibilityDebounce: Runnable? = null
    private var visibilityWatcher: (() -> Unit)? = null
    private var readyTimeout: Runnable? = null
    private val networkErrorMessage = "无法访问 YouTube，请检查网络"

    private val _ui = MutableStateFlow(ListenYoutubeUi())
    val ui: StateFlow<ListenYoutubeUi> = _ui.asStateFlow()

    val hasWebView: Boolean get() = webView != null

    init {
        // Experimental YouTube sign-in: reload the player after sign-in / sign-out
        // so it picks up (or drops) the shared WebView cookies.
        ListenYoutubeAuth.refresh()
        ListenYoutubeAuth.addListener { main.post { reloadForAuthChange() } }
    }

    private fun reloadForAuthChange() {
        val view = webView ?: return
        val id = wantedId ?: return
        loadHtml(view, id)
    }

    fun prepare(videoId: String, positionMs: Long) {
        main.post {
            wantedId = videoId
            targetPositionMs = positionMs.coerceAtLeast(0L)
            // Not a new load: do NOT reset error/hint here — prepare() runs on every room update.
            if (_ui.value.videoId != videoId) {
                _ui.update { it.copy(videoId = videoId, error = null, errorCode = null) }
            }
            val view = webView
            if (view != null) {
                if (loadedId != videoId) {
                    loadHtml(view, videoId)
                } else if (playerReady) {
                    // Same video already loaded: never seek here; the periodic
                    // sync decides (and only seeks on a large drift).
                    maybeStartPlayback()
                }
            }
        }
    }

    fun unload() {
        main.post { unloadOnMain() }
    }

    /** Called every few seconds by the room sync loop. Polls getCurrentTime once and may seek. Never changes the rate. */
    fun syncTo(positionMs: Long) {
        main.post {
            targetPositionMs = positionMs.coerceAtLeast(0L)
            val view = webView ?: return@post
            if (!playerReady || loadedId == null) return@post
            if (!aligned || playerState == ListenYoutubePolicy.YT_STATE_UNSTARTED ||
                playerState == ListenYoutubePolicy.YT_STATE_CUED ||
                playerState == ListenYoutubePolicy.YT_STATE_PAUSED
            ) {
                // The first playVideo() can be swallowed while the iframe is still
                // starting, which leaves the opening silent until a layout pass.
                // Retry on the 3 s room tick (maybeStartPlayback is itself
                // rate-limited and only runs while the app is in the foreground).
                maybeStartPlayback()
            }
            if (!aligned) return@post
            view.evaluateJavascript(
                "(function(){try{return String(player && player.getCurrentTime ? player.getCurrentTime() : -1)}catch(e){return '-1'}})()",
            ) { raw ->
                val seconds = raw?.trim()?.removeSurrounding("\"")?.toDoubleOrNull() ?: return@evaluateJavascript
                if (seconds < 0.0) return@evaluateJavascript
                val playerMs = (seconds * 1000.0).toLong()
                val now = System.currentTimeMillis()
                val decision = ListenYoutubePolicy.decideYoutubeSync(
                    playerMs = playerMs,
                    targetMs = targetPositionMs,
                    playerState = playerState,
                    nowMs = now,
                    lastSeekAtMs = lastSeekAtMs,
                )
                if (decision.seek) {
                    seekTo(targetPositionMs)
                }
            }
        }
    }

    private fun seekTo(positionMs: Long) {
        lastSeekAtMs = System.currentTimeMillis()
        seekCount += 1
        js("player.seekTo(${positionMs / 1000.0}, true);")
    }

    /**
     * Ask for the lowest quality. setPlaybackQuality is deprecated in the IFrame API
     * (documented as having no effect) and setPlaybackQualityRange is undocumented, so
     * this is best effort.
     */
    private fun applyLowestQuality(initial: Boolean) {
        js(
            (if (initial) "player.setPlaybackRate && player.setPlaybackRate(1);" else "") +
                "player.setPlaybackQuality && player.setPlaybackQuality('tiny');" +
                "player.setPlaybackQualityRange && player.setPlaybackQualityRange('tiny','tiny');",
        )
    }

    /**
     * Provide a WebView for [androidx.compose.ui.viewinterop.AndroidView].
     * Returns null when the player must not exist (switch off / not listening).
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun obtainWebView(context: Context, allowedToCreate: Boolean): WebView? {
        if (!allowedToCreate) {
            unloadOnMain()
            return null
        }
        val existing = webView
        if (existing != null) {
            (existing.parent as? android.view.ViewGroup)?.removeView(existing)
            return existing
        }
        // Use the Compose/Activity context so the official IFrame can use a real
        // window and hardware acceleration. Destroyed in unloadOnMain().
        attachedContext = context
        val view = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            // Same system cookie store as the YouTube sign-in screen; the embed
            // iframe is third-party to the app's base URL, so allow third-party cookies.
            val cookies = android.webkit.CookieManager.getInstance()
            cookies.setAcceptCookie(true)
            cookies.setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(JsBridge(), "Redollars")
            webViewClient = object : WebViewClient() {
                // Only guard top-level navigation. Never veto the embed iframe's own
                // navigations/redirects (consent, embed host redirects): blocking
                // those would break the official player.
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    if (request?.isForMainFrame != true) return false
                    return shouldStayInPlayer(request.url?.toString())
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?,
                ) {
                    if (request?.isForMainFrame == true) {
                        main.post {
                            _ui.update { it.copy(error = networkErrorMessage) }
                        }
                    }
                }
            }
            webChromeClient = WebChromeClient()
        }
        view.setBackgroundColor(android.graphics.Color.BLACK)
        if (mk.ry.redollars.BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        webView = view
        watchVisibility(view)
        val id = wantedId
        if (id != null) loadHtml(view, id)
        return view
    }

    fun onDetached(view: WebView) {
        main.post {
            if (webView === view && view.parent == null) {
                // Stay alive briefly so a host move (top bar ↔ sheet) can reattach.
                // If nobody reattaches and we are no longer allowed to play, unload.
                main.post {
                    if (webView === view && view.parent == null && wantedId == null) {
                        unloadOnMain()
                    }
                }
            }
        }
    }

    /**
     * Layout/position callbacks fire on every layout pass of the window; coalesce
     * them so they can never turn into a stream of player calls.
     */
    fun onHostVisibilityChanged() {
        main.post {
            visibilityDebounce?.let { main.removeCallbacks(it) }
            val r = Runnable { maybeStartPlayback() }
            visibilityDebounce = r
            main.postDelayed(r, 300L)
        }
    }

    /** App went to the background / lost the screen: stop the sound. */
    fun onHostStopped() {
        main.post {
            hostForeground = false
            js("player.pauseVideo && player.pauseVideo();")
            webView?.onPause()
        }
    }

    /** App is back on screen: resume the WebView and play again. */
    fun onHostStarted() {
        main.post {
            hostForeground = true
            val view = webView ?: return@post
            view.onResume()
            view.requestLayout()
            view.invalidate()
            maybeStartPlayback()
        }
    }

    private fun loadHtml(view: WebView, videoId: String) {
        loadedId = videoId
        playerReady = false
        buffering = false
        aligned = false
        playerState = ListenYoutubePolicy.YT_STATE_UNSTARTED
        lastSeekAtMs = 0L
        seekCount = 0
        _ui.update { it.copy(prepared = false, error = null, errorCode = null) }
        readyTimeout?.let { main.removeCallbacks(it) }
        val timeout = Runnable {
            if (loadedId == videoId && !playerReady && _ui.value.error == null) {
                _ui.update { it.copy(error = networkErrorMessage) }
            }
        }
        readyTimeout = timeout
        main.postDelayed(timeout, 20_000L)
        ListenYoutubeAuth.refresh()
        val html = ListenYoutubeEmbed.html(videoId, ListenYoutubeEmbed.Mode.PLAYBACK)
        // baseUrl = https://<applicationId>: this is what makes the WebView send
        // that Referer for the embed iframe (YouTube "Set the Referer").
        view.loadDataWithBaseURL(
            ListenYoutubeEmbed.baseUrl(),
            html,
            "text/html",
            "UTF-8",
            null,
        )
    }

    /**
     * Start (or keep) the sound once the official player is ready. The host is a
     * 1 dp sliver, so there is no viewport to check any more: audio-only playback
     * only waits for the player to be ready and for the app to be on screen.
     */
    private fun maybeStartPlayback() {
        val view = webView ?: return
        if (!playerReady || wantedId == null) return
        if (!hostForeground) {
            // Backgrounded: no sound. A later ON_START starts it again.
            js("player.pauseVideo && player.pauseVideo();")
            return
        }
        // Not laid out yet: do nothing and let the next layout callback retry.
        if (!view.isShown) return
        val firstAlign = !aligned
        if (!aligned) {
            // One-time alignment to the room clock, then play. Later calls never seek.
            aligned = true
            val initial = ListenYoutubePolicy.initialSeekMs(targetPositionMs)
            if (initial != null) seekTo(initial)
        }
        val state = playerState
        val now = System.currentTimeMillis()
        if (state != ListenYoutubePolicy.YT_STATE_PLAYING &&
            state != ListenYoutubePolicy.YT_STATE_BUFFERING &&
            now - lastPlayCallAtMs > 1_500L
        ) {
            lastPlayCallAtMs = now
            if (!firstAlign && now - lastSeekAtMs > 5_000L && (
                    state == ListenYoutubePolicy.YT_STATE_UNSTARTED ||
                        state == ListenYoutubePolicy.YT_STATE_CUED ||
                        state == ListenYoutubePolicy.YT_STATE_ENDED
                    )
            ) {
                // (Re)starting from a cued/unstarted/ended player begins at 0: put it at
                // the room position first so the intro is never replayed mid-song.
                ListenYoutubePolicy.initialSeekMs(targetPositionMs)?.let { seekTo(it) }
            }
            js("player.playVideo && player.playVideo();")
        }
    }

    private fun watchVisibility(view: WebView) {
        val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            maybeStartPlayback()
        }
        visibilityWatcher = {
            view.viewTreeObserver.removeOnGlobalLayoutListener(listener)
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> maybeStartPlayback() }
    }

    private fun js(code: String) {
        webView?.evaluateJavascript("try{$code}catch(e){}", null)
    }

    private fun unloadOnMain() {
        wantedId = null
        loadedId = null
        playerReady = false
        buffering = false
        readyTimeout?.let { main.removeCallbacks(it) }
        readyTimeout = null
        visibilityWatcher?.invoke()
        visibilityWatcher = null
        val view = webView
        webView = null
        if (view != null) {
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.removeJavascriptInterface("Redollars")
            view.loadUrl("about:blank")
            view.stopLoading()
            view.destroy()
        }
        _ui.value = ListenYoutubeUi()
    }

    private fun shouldStayInPlayer(url: String?): Boolean {
        val u = url ?: return false
        // Keep the official IFrame on this page so the visible player is not replaced.
        val stay = u.startsWith(ListenYoutubePolicy.IFRAME_ORIGIN) ||
            u.contains("youtube.com/embed") ||
            u.contains("youtube-nocookie.com/embed") ||
            u.contains("youtube.com/iframe") ||
            u.startsWith("javascript:") ||
            u.startsWith("about:") ||
            u.startsWith("data:")
        return !stay
    }

    @Keep
    inner class JsBridge {
        @JavascriptInterface
        fun onReady() {
            main.post {
                playerReady = true
                _ui.update { it.copy(prepared = true) }
                // Fixed 1x; only the sound is used, so a modest quality keeps the
                // decoder cheap. YouTube may ignore the hint.
                applyLowestQuality(initial = true)
                maybeStartPlayback()
            }
        }

        @JavascriptInterface
        fun onState(state: Int) {
            main.post {
                playerState = state
                buffering = state == ListenYoutubePolicy.YT_STATE_BUFFERING
                if (state == ListenYoutubePolicy.YT_STATE_PLAYING) {
                    applyLowestQuality(initial = false)
                }
                // state 0 (ended): the repository near-end refresh will pick up the next track
            }
        }

        @JavascriptInterface
        fun onVis(state: String) {
            main.post {
                // If Chromium thinks the page is hidden while we are on screen, YouTube may
                // keep only the audio. Make sure the WebView is resumed and visible.
                if (state == "hidden") {
                    webView?.let { v ->
                        v.visibility = android.view.View.VISIBLE
                        v.onResume()
                        v.resumeTimers()
                        v.requestLayout()
                    }
                }
            }
        }

        @JavascriptInterface
        fun onRender(info: String) {
            // kept so the embed page can call it; no longer shown in the UI
        }

        @JavascriptInterface
        fun onDiag(info: String) {
            // kept so the embed page can call it; no longer shown in the UI
        }

        @JavascriptInterface
        fun onError(code: Int) {
            android.util.Log.w("ListenYoutube", "IFrame onError=$code origin=${ListenYoutubeEmbed.appOrigin} id=$loadedId")
            main.post {
                _ui.update {
                    it.copy(error = ListenYoutubePolicy.compactErrorMessage(code), errorCode = code, prepared = true)
                }
            }
        }
    }
}
