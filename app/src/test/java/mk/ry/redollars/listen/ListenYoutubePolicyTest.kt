package mk.ry.redollars.listen

import mk.ry.redollars.net.SOURCE_NETEASE
import mk.ry.redollars.net.SOURCE_YOUTUBE
import mk.ry.redollars.net.ListenTrackDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenYoutubePolicyTest {

    private val id = "yDVEuISEr1Q"

    @Test
    fun switchOffNeverCreatesAPlayer() {
        assertFalse(
            ListenYoutubePolicy.shouldCreatePlayer(
                settingEnabled = false,
                listening = true,
                isYoutube = true,
                videoId = id,
                visibleHost = true,),
        )
        assertFalse(
            ListenYoutubePolicy.shouldCreatePlayer(
                settingEnabled = false,
                listening = false,
                isYoutube = true,
                videoId = id,
                visibleHost = true,),
        )
    }

    @Test
    fun playerIsCreatedOnlyWhenEnabledListeningAndYoutube() {
        assertTrue(
            ListenYoutubePolicy.shouldCreatePlayer(
                settingEnabled = true,
                listening = true,
                isYoutube = true,
                videoId = id,
                visibleHost = true,),
        )
        assertFalse(
            "not listening: do not load the IFrame",
            ListenYoutubePolicy.shouldCreatePlayer(true, listening = false, isYoutube = true, videoId = id, visibleHost = true),
        )
        assertFalse(
            ListenYoutubePolicy.shouldCreatePlayer(true, listening = true, isYoutube = false, videoId = id, visibleHost = true),
        )
        assertFalse(
            ListenYoutubePolicy.shouldCreatePlayer(true, listening = true, isYoutube = true, videoId = null, visibleHost = true),
        )
        assertFalse(
            ListenYoutubePolicy.shouldCreatePlayer(true, listening = true, isYoutube = true, videoId = "  ", visibleHost = true),
        )
    }

    @Test
    fun hiddenMiniBarWithoutSheetDoesNotCreateAPlayer() {
        assertFalse(
            ListenYoutubePolicy.youtubeHostVisible(showMiniBar = false, listenSheetOpen = false),
        )
        assertFalse(
            "hiding the top bar must not leave a hidden YouTube player that still plays audio",
            ListenYoutubePolicy.shouldCreatePlayer(
                settingEnabled = true,
                listening = true,
                isYoutube = true,
                videoId = id,
                visibleHost = false,
            ),
        )
    }

    @Test
    fun hiddenMiniBarCanShowPlayerInTheOpenSheet() {
        assertTrue(
            ListenYoutubePolicy.youtubeHostVisible(showMiniBar = false, listenSheetOpen = true),
        )
        assertTrue(ListenYoutubePolicy.youtubeHostVisible(showMiniBar = true, listenSheetOpen = false))
        assertTrue(
            ListenYoutubePolicy.shouldCreatePlayer(
                settingEnabled = true,
                listening = true,
                isYoutube = true,
                videoId = id,
                visibleHost = true,
            ),
        )
    }

    @Test
    fun videoIdFromSourceIdAndCommonUrls() {
        assertEquals(id, ListenYoutubePolicy.videoId(id, ""))
        assertEquals(id, ListenYoutubePolicy.videoId(null, "https://www.youtube.com/watch?v=$id"))
        assertEquals(id, ListenYoutubePolicy.videoId(null, "https://youtu.be/$id"))
        assertEquals(id, ListenYoutubePolicy.videoId(null, "https://www.youtube.com/embed/$id"))
        assertEquals(id, ListenYoutubePolicy.videoId(null, "https://www.youtube.com/shorts/$id"))
        assertEquals(id, ListenYoutubePolicy.videoId(null, "https://www.youtube.com/live/$id?feature=share"))
        assertNull(ListenYoutubePolicy.videoId("not-an-id", "https://example.com/watch?v=nope"))
        val yt = ListenTrackDto(id = 1, source = SOURCE_YOUTUBE, sourceId = id, playUrl = "https://youtu.be/$id")
        val ne = ListenTrackDto(id = 2, source = SOURCE_NETEASE, sourceId = "123", playUrl = "https://music.163.com")
        assertEquals(id, ListenYoutubePolicy.videoId(yt))
        assertNull(ListenYoutubePolicy.videoId(ne))
    }

    @Test
    fun viewportMustBeAtLeast200PixelsOnBothSides() {
        assertTrue(ListenYoutubePolicy.isViewportLargeEnough(200, 200))
        assertTrue(ListenYoutubePolicy.isViewportLargeEnough(360, 202))
        assertFalse(ListenYoutubePolicy.isViewportLargeEnough(199, 200))
        assertFalse(ListenYoutubePolicy.isViewportLargeEnough(200, 199))
        assertFalse(ListenYoutubePolicy.isViewportLargeEnough(0, 400))
        assertFalse(ListenYoutubePolicy.isViewportLargeEnough(1, 1))
    }

    @Test
    fun minSideDpCoversTwoHundredPixelsOnLowDensity() {
        assertEquals(200f, ListenYoutubePolicy.minSideDp(1f), 0.01f)
        assertEquals(200f, ListenYoutubePolicy.minSideDp(2f), 0.01f)
        assertEquals(200f, ListenYoutubePolicy.minSideDp(3f), 0.01f)
        // ldpi 0.75: 200.dp would be only 150px, so we raise the dp side.
        assertEquals(200f / 0.75f, ListenYoutubePolicy.minSideDp(0.75f), 0.05f)
        assertTrue(ListenYoutubePolicy.minSideDp(0.75f) * 0.75f >= 200f - 0.5f)
    }

    @Test
    fun autoplayRequiresMostOfALargeEnoughViewportOnScreen() {
        assertFalse("too small", ListenYoutubePolicy.canAutoplay(1f, 199, 200))
        assertFalse("not more than half visible", ListenYoutubePolicy.canAutoplay(0.5f, 200, 200))
        assertFalse(ListenYoutubePolicy.canAutoplay(0.4f, 400, 300))
        assertTrue(ListenYoutubePolicy.canAutoplay(0.51f, 200, 200))
        assertTrue(ListenYoutubePolicy.canAutoplay(1f, 360, 202))
        val half = ListenYoutubePolicy.visibleFraction(200, 200, 200, 100)
        assertEquals(0.5f, half, 0.001f)
        assertFalse(ListenYoutubePolicy.canAutoplay(half, 200, 200))
        val most = ListenYoutubePolicy.visibleFraction(400, 200, 400, 150)
        assertEquals(0.75f, most, 0.001f)
        assertTrue(ListenYoutubePolicy.canAutoplay(most, 400, 200))
        assertEquals(0f, ListenYoutubePolicy.visibleFraction(0, 200, 0, 0), 0f)
    }

    @Test
    fun errorCodesAreDistinguishedAndShowTheCode() {
        for (code in listOf(2, 5, 100, 101, 150, 152, 153, 999)) {
            assertTrue("code $code must be visible", ListenYoutubePolicy.errorMessage(code).contains("错误 $code"))
        }
        // 101/150: owner disallows embedding (or identity not recognised) — not the same text as 153/152
        assertTrue(ListenYoutubePolicy.errorMessage(101).contains("嵌入"))
        assertTrue(ListenYoutubePolicy.errorMessage(150).contains("嵌入"))
        // 150 can be YouTube's bot check: say so and suggest signing in / changing network.
        assertTrue(ListenYoutubePolicy.errorMessage(150).contains("机器人验证"))
        assertTrue(ListenYoutubePolicy.errorMessage(150).contains("登录 YouTube"))
        assertTrue(ListenYoutubePolicy.errorMessage(150).contains("换一个网络"))
        assertTrue(ListenYoutubePolicy.errorMessage(153).contains("Referer"))
        assertTrue(ListenYoutubePolicy.errorMessage(152).contains("来源标识"))
        assertFalse(ListenYoutubePolicy.errorMessage(153).contains("不允许嵌入"))
        assertFalse(ListenYoutubePolicy.errorMessage(152).contains("不允许嵌入"))
        assertTrue(ListenYoutubePolicy.errorMessage(100).contains("找不到"))
    }

    @Test
    fun compactPlayerErrorIsOneLineAndMentionsTheCode() {
        for (code in listOf(2, 5, 100, 101, 150, 152, 153, 999)) {
            val text = ListenYoutubePolicy.compactErrorMessage(code)
            assertTrue("code $code must be visible", text.contains("错误 $code"))
            assertTrue(text.contains("播放失败"))
            assertFalse("must be a single short line", "\n" in text)
        }
        assertEquals("播放失败（错误 150），可在界面设置登录 YouTube", ListenYoutubePolicy.compactErrorMessage(150))
        assertFalse(ListenYoutubePolicy.compactErrorMessage(150).contains("在 YouTube 打开"))
    }

    @Test
    fun embedIdentityIsTheAppIdNotYoutubeOrAnotherSite() {
        assertEquals("https://mk.ry.redollars", ListenYoutubeEmbed.originFor("mk.ry.redollars"))
        assertEquals("https://mk.ry.redollars", ListenYoutubeEmbed.originFor("  MK.RY.Redollars "))
        assertEquals("https://mk.ry.redollars/", ListenYoutubeEmbed.baseUrl("https://mk.ry.redollars"))
        val origin = ListenYoutubeEmbed.originFor("mk.ry.redollars")
        for (mode in ListenYoutubeEmbed.Mode.values()) {
            val html = ListenYoutubeEmbed.html(id, mode, origin)
            assertTrue(html.contains("origin=https%3A%2F%2Fmk.ry.redollars"))
            assertTrue(html.contains("widget_referrer=https%3A%2F%2Fmk.ry.redollars"))
            assertTrue(html.contains("enablejsapi=1"))
            assertTrue(html.contains("""<meta name="referrer" content="strict-origin-when-cross-origin"/>"""))
            assertTrue(html.contains("""referrerpolicy="strict-origin-when-cross-origin""""))
            assertTrue(html.contains("https://www.youtube.com/embed/$id"))
            assertFalse("must not claim another site", html.contains("rd.ry.mk"))
            assertFalse("never claim youtube.com as the origin", html.contains("origin=https%3A%2F%2Fwww.youtube.com"))
            assertTrue(html.contains("https://www.youtube.com/iframe_api"))
            assertTrue(html.contains("new YT.Player('player'"))
        }
    }

    @Test
    fun embedPageNeverHidesThePlayer() {
        val html = ListenYoutubeEmbed.html(id, ListenYoutubeEmbed.Mode.PLAYBACK, "https://mk.ry.redollars")
        for (bad in listOf("opacity:0", "opacity: 0", "display:none", "visibility:hidden", "width:1px", "height:1px", "left:-")) {
            assertFalse("embed page must not hide the player: $bad", html.replace(" ", "").contains(bad.replace(" ", "")))
        }
        assertTrue(html.contains("width:100%;height:100%"))
        // the measure page only reads the duration; it never starts playback
        val measure = ListenYoutubeEmbed.html(id, ListenYoutubeEmbed.Mode.MEASURE, "https://mk.ry.redollars")
        assertFalse(measure.contains("playVideo"))
        assertTrue(measure.contains("getDuration"))
        assertTrue(html.contains("onStateChange"))
        assertFalse(measure.contains("onStateChange"))
    }

    @Test
    fun dumpEmbedHtmlForBrowserExperiment() {
        val dir = System.getenv("DUMP_YT_HTML") ?: return
        java.io.File(dir).mkdirs()
        java.io.File(dir, "play.html").writeText(ListenYoutubeEmbed.html(id, ListenYoutubeEmbed.Mode.PLAYBACK, ListenYoutubeEmbed.originFor("mk.ry.redollars")))
        java.io.File(dir, "measure.html").writeText(ListenYoutubeEmbed.html(id, ListenYoutubeEmbed.Mode.MEASURE, ListenYoutubeEmbed.originFor("mk.ry.redollars")))
    }

    @Test
    fun queueInputRecognizesYoutubeAndLeavesNeteaseAlone() {
        assertEquals(id, ListenYoutubePolicy.videoIdFromQueueInput("https://www.youtube.com/watch?v=$id"))
        assertEquals(id, ListenYoutubePolicy.videoIdFromQueueInput("https://youtu.be/$id"))
        assertEquals(id, ListenYoutubePolicy.videoIdFromQueueInput(id))
        assertNull(ListenYoutubePolicy.videoIdFromQueueInput("https://music.163.com/#/song?id=12345"))
        assertNull(ListenYoutubePolicy.videoIdFromQueueInput("https://163cn.tv/abc"))
        assertNull(ListenYoutubePolicy.videoIdFromQueueInput("186516"))
        assertNull(ListenYoutubePolicy.videoIdFromQueueInput(""))
        assertNull(ListenYoutubePolicy.videoIdFromQueueInput("https://www.bilibili.com/video/BV1dPxn6nEEj/?p=1"))
        assertNull(ListenYoutubePolicy.videoIdFromQueueInput("https://b23.tv/abcdefg"))
        assertNull(ListenYoutubePolicy.videoIdFromQueueInput("BV1dPxn6nEEj"))
    }

    @Test
    fun youtubeQueueIsNotSubmittedWithoutDuration() {
        val rejected = ListenYoutubePolicy.decideQueueSubmit("https://youtu.be/$id", durationMs = null)
        assertTrue(rejected is ListenYoutubePolicy.QueueSubmitDecision.Reject)
        val rejectedZero = ListenYoutubePolicy.decideQueueSubmit("https://youtu.be/$id", durationMs = 0L)
        assertTrue(rejectedZero is ListenYoutubePolicy.QueueSubmitDecision.Reject)
    }

    @Test
    fun youtubeQueueSubmitIncludesDurationMs() {
        val decided = ListenYoutubePolicy.decideQueueSubmit("https://youtu.be/$id", durationMs = 183_000L)
        val submit = decided as ListenYoutubePolicy.QueueSubmitDecision.Submit
        assertEquals("https://youtu.be/$id", submit.request.input)
        assertEquals(183_000L, submit.request.durationMs)
    }

    @Test
    fun neteaseQueueCanSubmitInputOnly() {
        val decided = ListenYoutubePolicy.decideQueueSubmit("186516", durationMs = null)
        val submit = decided as ListenYoutubePolicy.QueueSubmitDecision.Submit
        assertEquals("186516", submit.request.input)
        assertNull(submit.request.durationMs)
        val fromUrl = ListenYoutubePolicy.decideQueueSubmit(
            "https://music.163.com/#/song?id=186516",
            durationMs = null,
        ) as ListenYoutubePolicy.QueueSubmitDecision.Submit
        assertNull(fromUrl.request.durationMs)
    }

    @Test
    fun bilibiliQueueCanSubmitInputOnlyAndIsNotTreatedAsYoutube() {
        val url = "https://www.bilibili.com/video/BV1dPxn6nEEj/?p=1"
        val decided = ListenYoutubePolicy.decideQueueSubmit(url, durationMs = null)
        assertTrue(decided is ListenYoutubePolicy.QueueSubmitDecision.Submit)
        val request = (decided as ListenYoutubePolicy.QueueSubmitDecision.Submit).request
        assertEquals(url, request.input)
        assertNull(request.durationMs)

        val fromBv = ListenYoutubePolicy.decideQueueSubmit("BV1dPxn6nEEj", durationMs = null)
        assertTrue(fromBv is ListenYoutubePolicy.QueueSubmitDecision.Submit)
        assertNull((fromBv as ListenYoutubePolicy.QueueSubmitDecision.Submit).request.durationMs)
    }


    @Test
    fun durationMsFromOfficialPlayerSeconds() {
        assertEquals(183_000L, ListenYoutubePolicy.durationMsFromPlayerSeconds(183.0))
        assertEquals(1_500L, ListenYoutubePolicy.durationMsFromPlayerSeconds(1.5))
        assertNull(ListenYoutubePolicy.durationMsFromPlayerSeconds(0.0))
        assertNull(ListenYoutubePolicy.durationMsFromPlayerSeconds(-1.0))
        assertNull(ListenYoutubePolicy.durationMsFromPlayerSeconds(Double.NaN))
    }

    // ---- IFrame sync (1.6.5): seek only on a large drift, never chase with the rate ----

    private fun yt(
        player: Long, target: Long, state: Int = ListenYoutubePolicy.YT_STATE_PLAYING,
        now: Long = 100_000L, lastSeek: Long = 0L,
    ) = ListenYoutubePolicy.decideYoutubeSync(player, target, state, now, lastSeek)

    @Test
    fun youtubeSmallDriftNeverSeeks() {
        for (driftMs in listOf(0L, 300L, 900L, 2_000L, 3_999L, -3_999L, -1_500L)) {
            assertFalse("drift $driftMs", yt(60_000L + driftMs, 60_000L).seek)
        }
    }

    @Test
    fun youtubeLargeDriftSeeksOnceThenCoolsDown() {
        val first = yt(50_000L, 60_000L)
        assertTrue(first.seek)
        assertEquals(-10_000L, first.driftMs)
        // right after the seek the player may still report the old position: no second seek
        assertFalse(yt(50_500L, 61_000L, now = 103_000L, lastSeek = 100_000L).seek)
        assertFalse(yt(50_500L, 70_000L, now = 100_000L + ListenYoutubePolicy.YT_SEEK_COOLDOWN_MS - 1, lastSeek = 100_000L).seek)
        // once the cooldown passed a still-large drift may seek again
        assertTrue(yt(50_500L, 70_000L, now = 100_000L + ListenYoutubePolicy.YT_SEEK_COOLDOWN_MS, lastSeek = 100_000L).seek)
    }

    @Test
    fun youtubeBufferingNeedsABiggerDriftToSeek() {
        val buffering = ListenYoutubePolicy.YT_STATE_BUFFERING
        assertFalse(yt(51_000L, 60_000L, state = buffering).seek) // 9s < 10s
        assertTrue(yt(49_000L, 60_000L, state = buffering).seek) // 11s
    }

    @Test
    fun youtubeNeverSeeksWhenNotPlaying() {
        for (state in listOf(
            ListenYoutubePolicy.YT_STATE_UNSTARTED, ListenYoutubePolicy.YT_STATE_PAUSED,
            ListenYoutubePolicy.YT_STATE_CUED, ListenYoutubePolicy.YT_STATE_ENDED,
        )) {
            assertFalse(yt(0L, 90_000L, state = state).seek)
        }
    }

    @Test
    fun youtubeSimulatedSessionHasFewSeeks() {
        // 10 minutes of 3s sync ticks: player 1.5s behind with ±0.5s jitter, one 9s stall at 200s.
        var lastSeek = 0L
        var seeks = 0
        var player = 0L
        var t = 0L
        while (t < 600_000L) {
            val target = t
            if (t == 200_000L) player -= 9_000L
            player = maxOf(player, 0L) + 3_000L
            val jitter = if ((t / 3_000L) % 2 == 0L) 500L else -500L
            val reported = if (t < 200_000L || t > 215_000L) target - 1_500L + jitter else player
            val d = yt(reported, target, now = t + 1L, lastSeek = lastSeek)
            if (d.seek) { seeks++; lastSeek = t + 1L; player = target }
            t += 3_000L
        }
        assertTrue("seeks=$seeks", seeks <= 2)
    }

    @Test
    fun youtubeInitialAlignmentOnlyWhenPastTheOpening() {
        assertNull(ListenYoutubePolicy.initialSeekMs(0L))
        assertNull(ListenYoutubePolicy.initialSeekMs(ListenPlaybackPolicy.START_FROM_ZERO_MS))
        assertEquals(30_000L, ListenYoutubePolicy.initialSeekMs(30_000L))
    }

    @Test
    fun playerStateLabelsAreReadable() {
        assertEquals("播放中", ListenYoutubePolicy.playerStateLabel(1))
        assertEquals("缓冲中", ListenYoutubePolicy.playerStateLabel(3))
        assertEquals("未就绪", ListenYoutubePolicy.playerStateLabel(null))
    }

    @Test
    fun playbackEmbedUsesOpaqueBlackBackground() {
        val html = ListenYoutubeEmbed.html(id, ListenYoutubeEmbed.Mode.PLAYBACK, transparent = false)
        assertTrue(html.contains("background:#000"))
        assertFalse(html.contains("background:transparent"))
        assertFalse(html.contains("opacity"))
        assertFalse(html.contains("display:none"))
        assertFalse(html.contains("visibility:hidden"))
    }

    @Test
    fun playerViewportIsAtLeast200Px() {
        for (density in listOf(0.75f, 1f, 2.625f, 3f)) {
            val px = ListenYoutubePolicy.minSideDp(density) * density
            assertTrue("density $density", px >= 200f)
            assertTrue(ListenYoutubePolicy.minSideDp(density) >= 200f)
        }
    }
}
