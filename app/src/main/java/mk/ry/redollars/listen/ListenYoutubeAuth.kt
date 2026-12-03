package mk.ry.redollars.listen

import android.webkit.CookieManager
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Optional YouTube sign-in for the official IFrame player (experimental).
 *
 * The sign-in page is Google's own page, loaded as-is in a full-screen
 * WebView ([mk.ry.redollars.ui.listen.YoutubeLoginActivity]); the player
 * WebViews share the same system [CookieManager]. This object never stores,
 * uploads, logs or returns a cookie value: it only checks whether a login
 * cookie *name* exists (a boolean) and, on sign-out, expires google/youtube
 * cookies by name. Other cookies in the shared store (Bangumi) are untouched.
 */
object ListenYoutubeAuth {
    const val LOGIN_URL =
        "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F"

    private val LOGIN_COOKIE_NAMES = setOf(
        "SID", "SAPISID", "__Secure-1PSID", "__Secure-3PSID", "__Secure-1PAPISID", "__Secure-3PAPISID",
        "LOGIN_INFO",
    )

    /** Cookie URLs (hosts) whose cookies are expired on sign-out. */
    private val CLEAR_HOSTS = listOf(
        "youtube.com", "www.youtube.com", "m.youtube.com", "accounts.youtube.com",
        "youtube-nocookie.com", "www.youtube-nocookie.com",
        "google.com", "www.google.com", "accounts.google.com",
    )

    private val _loggedIn = MutableStateFlow(false)
    val loggedIn: StateFlow<Boolean> = _loggedIn.asStateFlow()

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Called (on the calling thread) whenever the signed-in state changes. */
    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    /** True if a cookie header contains a Google/YouTube login cookie *name*. Values are ignored. */
    fun hasLoginCookieName(cookieHeader: String?): Boolean {
        if (cookieHeader.isNullOrBlank()) return false
        return cookieHeader.split(';').any { part ->
            val name = part.substringBefore('=').trim()
            name in LOGIN_COOKIE_NAMES
        }
    }

    /** Names only (never values) from a cookie header. */
    internal fun cookieNames(cookieHeader: String?): List<String> {
        if (cookieHeader.isNullOrBlank()) return emptyList()
        return cookieHeader.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }
    }

    /** Re-reads the signed-in state from the shared cookie store; notifies listeners on change. */
    fun refresh(): Boolean {
        val now = runCatching {
            val cm = CookieManager.getInstance()
            hasLoginCookieName(cm.getCookie("https://www.youtube.com/")) ||
                hasLoginCookieName(cm.getCookie("https://accounts.google.com/"))
        }.getOrDefault(false)
        val changed = _loggedIn.value != now
        _loggedIn.value = now
        if (changed) listeners.forEach { runCatching { it() } }
        return now
    }

    /** Expires google/youtube cookies (by name) and refreshes the state. */
    fun logout() {
        runCatching {
            val cm = CookieManager.getInstance()
            for (host in CLEAR_HOSTS) {
                val url = "https://$host/"
                for (name in cookieNames(cm.getCookie(url))) {
                    for (domain in listOf(null, "Domain=$host", "Domain=.$host")) {
                        val attrs = listOfNotNull(
                            "Max-Age=0",
                            "Expires=Thu, 01 Jan 1970 00:00:00 GMT",
                            "Path=/",
                            "Secure",
                            domain,
                        ).joinToString("; ")
                        cm.setCookie(url, "$name=; $attrs")
                    }
                }
            }
            cm.flush()
        }
        refresh()
    }

    // ---- login-page URL classification (pure; unit-tested) ----

    fun isYoutubeContentUrl(url: String?): Boolean {
        val host = hostOf(url) ?: return false
        return (host == "youtube.com" || host.endsWith(".youtube.com")) && host != "accounts.youtube.com"
    }

    /** Google's "this browser or app may not be secure" rejection pages. */
    fun isGoogleBlockedUrl(url: String?): Boolean {
        val u = url ?: return false
        val host = hostOf(u) ?: return false
        if (!host.endsWith("google.com")) return false
        val lower = u.lowercase()
        return "disallowed_useragent" in lower || "/signin/rejected" in lower || "/v3/signin/rejected" in lower
    }

    private fun hostOf(url: String?): String? =
        runCatching { URI(url ?: return null).host?.lowercase() }.getOrNull()
}
