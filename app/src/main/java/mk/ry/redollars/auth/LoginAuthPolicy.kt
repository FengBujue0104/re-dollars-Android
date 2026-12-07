package mk.ry.redollars.auth

/**
 * Pure decisions for the "Bangumi login → component authorization (rymk-auth OAuth)"
 * reminder UI. After the Bangumi login, the app still has to obtain a backend token
 * through rymk-auth (auth.ry.mk → bgm.tv/oauth → back); until that finishes the user
 * cannot post/edit and push isn't registered. Unit-tested.
 */
object LoginAuthPolicy {

    enum class Stage {
        /** Nothing in flight. */
        Idle,
        /** Validating a stored backend token after the Bangumi session was found. */
        Checking,
        /** rymk-auth OAuth page is loading / waiting for the token. */
        Authorizing,
        /** Token received; exchanging/validating it with the backend. */
        Verifying,
    }

    data class Hint(val title: String, val body: String, val progress: Boolean)

    fun overlayHint(loggedIn: Boolean, stage: Stage, timedOut: Boolean, resumed: Boolean): Hint = when {
        !loggedIn -> Hint(
            title = "第 1 步：登录 Bangumi",
            body = "登录后 App 会自动进行「组件授权」，需要等几秒到半分钟。" +
                "看到「组件授权完成」之前请不要关闭页面或退出 App，否则无法发言。",
            progress = false,
        )
        timedOut -> Hint(
            title = "组件授权超时",
            body = "请点左上角的刷新按钮重试；如果页面上有「授权 / 允许」按钮，请先点它。",
            progress = false,
        )
        stage == Stage.Verifying -> Hint(
            title = "第 2 步：正在验证授权…",
            body = "马上就好，请不要退出 App。",
            progress = true,
        )
        stage == Stage.Checking -> Hint(
            title = "正在检查授权…",
            body = "请稍候，不要退出 App。",
            progress = true,
        )
        else -> Hint(
            title = if (resumed) "继续上次未完成的组件授权…" else "第 2 步：正在进行组件授权…",
            body = "页面会自动跳转几次；如果出现「授权 / 允许」按钮请点击。" +
                "完成前请不要关闭或退出 App。",
            progress = true,
        )
    }

    /** Closing the overlay while authorization is in flight asks for confirmation. */
    fun confirmClose(loggedIn: Boolean, stage: Stage): Boolean =
        loggedIn && stage != Stage.Idle

    /** Main screen banner: logged in, but the backend authorization isn't done and
     *  nothing is currently trying to finish it. */
    fun showResumeBanner(loggedIn: Boolean, authReady: Boolean, stage: Stage, loginVisible: Boolean): Boolean =
        loggedIn && !authReady && stage == Stage.Idle && !loginVisible

    /** Announce completion only when the user actually waited on the flow (not for a
     *  silent stored-token check on launch). */
    fun announceDone(previous: Stage): Boolean =
        previous == Stage.Authorizing || previous == Stage.Verifying
}
