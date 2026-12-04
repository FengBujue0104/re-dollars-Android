package mk.ry.redollars.listen

import mk.ry.redollars.net.ListenTrackDto
import mk.ry.redollars.net.SOURCE_BILIBILI
import mk.ry.redollars.net.SOURCE_NETEASE
import mk.ry.redollars.net.SOURCE_YOUTUBE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenBilibiliPolicyTest {

    @Test
    fun recognisesDocumentedQueueInputs() {
        assertTrue(ListenBilibiliPolicy.looksLikeQueueInput("https://www.bilibili.com/video/BV1dPxn6nEEj/?p=1"))
        assertTrue(ListenBilibiliPolicy.looksLikeQueueInput("https://m.bilibili.com/video/BV1dPxn6nEEj"))
        assertTrue(ListenBilibiliPolicy.looksLikeQueueInput("https://b23.tv/abcdefg"))
        assertTrue(ListenBilibiliPolicy.looksLikeQueueInput("https://www.b23.tv/BV1dPxn6nEEj"))
        assertTrue(ListenBilibiliPolicy.looksLikeQueueInput("BV1dPxn6nEEj"))
        assertTrue(ListenBilibiliPolicy.looksLikeQueueInput("bv1dpxn6neej"))
    }

    @Test
    fun ignoresNonBilibiliQueueInputs() {
        assertFalse(ListenBilibiliPolicy.looksLikeQueueInput(""))
        assertFalse(ListenBilibiliPolicy.looksLikeQueueInput("186516"))
        assertFalse(ListenBilibiliPolicy.looksLikeQueueInput("https://music.163.com/#/song?id=186516"))
        assertFalse(ListenBilibiliPolicy.looksLikeQueueInput("https://www.youtube.com/watch?v=yDVEuISEr1Q"))
        assertFalse(ListenBilibiliPolicy.looksLikeQueueInput("yDVEuISEr1Q"))
        // A 11-character fragment is not a BV id (live BV ids are 12 characters).
        assertFalse(ListenBilibiliPolicy.looksLikeQueueInput("BV1dPxn6nEE"))
    }

    @Test
    fun watchUrlPrefersServerPlayUrl() {
        val track = ListenTrackDto(
            source = SOURCE_BILIBILI,
            sourceId = "BV1dPxn6nEEj_p1",
            playUrl = "https://www.bilibili.com/video/BV1dPxn6nEEj/?p=1",
        )
        assertEquals(
            "https://www.bilibili.com/video/BV1dPxn6nEEj/?p=1",
            ListenBilibiliPolicy.watchUrl(track),
        )
    }

    @Test
    fun watchUrlFallsBackToObservedSourceId() {
        val fromPart = ListenBilibiliPolicy.watchUrl(
            ListenTrackDto(source = SOURCE_BILIBILI, sourceId = "BV1ZFkxz4Ep5_p2", playUrl = ""),
        )
        assertEquals("https://www.bilibili.com/video/BV1ZFkxz4Ep5/?p=2", fromPart)

        val fromBare = ListenBilibiliPolicy.watchUrlFromSourceId("BV1ZFkxz4Ep5")
        assertEquals("https://www.bilibili.com/video/BV1ZFkxz4Ep5/?p=1", fromBare)
    }

    @Test
    fun watchUrlIsNullForOtherSourcesOrUnusableFields() {
        assertNull(
            ListenBilibiliPolicy.watchUrl(
                ListenTrackDto(source = SOURCE_YOUTUBE, playUrl = "https://www.youtube.com/watch?v=yDVEuISEr1Q"),
            ),
        )
        assertNull(
            ListenBilibiliPolicy.watchUrl(
                ListenTrackDto(source = SOURCE_NETEASE, sourceId = "186516", playUrl = "https://music.163.com"),
            ),
        )
        assertNull(
            ListenBilibiliPolicy.watchUrl(
                ListenTrackDto(source = SOURCE_BILIBILI, sourceId = "not-a-bvid", playUrl = ""),
            ),
        )
    }
}
