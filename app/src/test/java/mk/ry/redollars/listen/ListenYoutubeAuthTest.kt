package mk.ry.redollars.listen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenYoutubeAuthTest {
    @Test
    fun loginCookieDetectionUsesNamesOnly() {
        assertFalse(ListenYoutubeAuth.hasLoginCookieName(null))
        assertFalse(ListenYoutubeAuth.hasLoginCookieName(""))
        assertFalse(ListenYoutubeAuth.hasLoginCookieName("VISITOR_INFO1_LIVE=abc; YSC=def; PREF=SID"))
        assertTrue(ListenYoutubeAuth.hasLoginCookieName("YSC=x; __Secure-3PSID=whatever; PREF=y"))
        assertTrue(ListenYoutubeAuth.hasLoginCookieName("LOGIN_INFO=zzz"))
        assertTrue(ListenYoutubeAuth.hasLoginCookieName("SAPISID=1"))
    }

    @Test
    fun cookieNamesDropValues() {
        assertEquals(listOf("A", "B", "C"), ListenYoutubeAuth.cookieNames("A=1; B=2;C=x=y"))
        assertEquals(emptyList<String>(), ListenYoutubeAuth.cookieNames(null))
    }

    @Test
    fun loginUrlIsGoogleServiceLoginForYoutube() {
        assertTrue(ListenYoutubeAuth.LOGIN_URL.startsWith("https://accounts.google.com/ServiceLogin?service=youtube"))
        assertTrue(ListenYoutubeAuth.LOGIN_URL.contains("continue=https%3A%2F%2Fwww.youtube.com%2F"))
    }

    @Test
    fun youtubeContentUrlDetection() {
        assertTrue(ListenYoutubeAuth.isYoutubeContentUrl("https://www.youtube.com/"))
        assertTrue(ListenYoutubeAuth.isYoutubeContentUrl("https://m.youtube.com/?app=m"))
        assertFalse(ListenYoutubeAuth.isYoutubeContentUrl("https://accounts.youtube.com/accounts/SetSID"))
        assertFalse(ListenYoutubeAuth.isYoutubeContentUrl("https://accounts.google.com/v3/signin/identifier"))
        assertFalse(ListenYoutubeAuth.isYoutubeContentUrl("https://evil-youtube.com.example.org/"))
        assertFalse(ListenYoutubeAuth.isYoutubeContentUrl(null))
    }

    @Test
    fun googleBlockedPages() {
        assertTrue(ListenYoutubeAuth.isGoogleBlockedUrl("https://accounts.google.com/v3/signin/rejected?x=1"))
        assertTrue(ListenYoutubeAuth.isGoogleBlockedUrl("https://accounts.google.com/signin/rejected"))
        assertTrue(ListenYoutubeAuth.isGoogleBlockedUrl("https://accounts.google.com/x?error=disallowed_useragent"))
        assertFalse(ListenYoutubeAuth.isGoogleBlockedUrl("https://accounts.google.com/v3/signin/identifier"))
        assertFalse(ListenYoutubeAuth.isGoogleBlockedUrl("https://example.com/signin/rejected"))
    }
}
