package mk.ry.redollars.auth

import mk.ry.redollars.auth.LoginAuthPolicy.Stage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginAuthPolicyTest {
    @Test fun loggedOutHintWarnsAboutAuthorization() {
        val h = LoginAuthPolicy.overlayHint(loggedIn = false, stage = Stage.Idle, timedOut = false, resumed = false)
        assertTrue(h.body.contains("组件授权"))
        assertFalse(h.progress)
    }

    @Test fun authorizingShowsProgress() {
        val h = LoginAuthPolicy.overlayHint(true, Stage.Authorizing, timedOut = false, resumed = false)
        assertTrue(h.progress)
        assertTrue(h.title.contains("组件授权"))
        val r = LoginAuthPolicy.overlayHint(true, Stage.Authorizing, timedOut = false, resumed = true)
        assertTrue(r.title.contains("上次"))
        assertTrue(LoginAuthPolicy.overlayHint(true, Stage.Verifying, false, false).progress)
        assertTrue(LoginAuthPolicy.overlayHint(true, Stage.Checking, false, false).progress)
    }

    @Test fun timeoutStopsSpinner() {
        val h = LoginAuthPolicy.overlayHint(true, Stage.Authorizing, timedOut = true, resumed = false)
        assertFalse(h.progress)
        assertTrue(h.title.contains("超时"))
    }

    @Test fun confirmCloseOnlyWhileInFlight() {
        assertTrue(LoginAuthPolicy.confirmClose(true, Stage.Authorizing))
        assertTrue(LoginAuthPolicy.confirmClose(true, Stage.Verifying))
        assertFalse(LoginAuthPolicy.confirmClose(true, Stage.Idle))
        assertFalse(LoginAuthPolicy.confirmClose(false, Stage.Authorizing))
    }

    @Test fun resumeBanner() {
        assertTrue(LoginAuthPolicy.showResumeBanner(true, false, Stage.Idle, false))
        assertFalse(LoginAuthPolicy.showResumeBanner(true, true, Stage.Idle, false))
        assertFalse(LoginAuthPolicy.showResumeBanner(true, false, Stage.Checking, false))
        assertFalse(LoginAuthPolicy.showResumeBanner(true, false, Stage.Idle, true))
        assertFalse(LoginAuthPolicy.showResumeBanner(false, false, Stage.Idle, false))
    }

    @Test fun announceOnlyAfterInteractiveFlow() {
        assertTrue(LoginAuthPolicy.announceDone(Stage.Authorizing))
        assertTrue(LoginAuthPolicy.announceDone(Stage.Verifying))
        assertFalse(LoginAuthPolicy.announceDone(Stage.Checking))
    }
}
