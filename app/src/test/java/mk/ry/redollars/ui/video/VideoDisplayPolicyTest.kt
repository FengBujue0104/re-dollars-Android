package mk.ry.redollars.ui.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDisplayPolicyTest {
    @Test fun landscapeAndPortrait() {
        assertTrue(VideoDisplayPolicy.isLandscape(1920, 1080))
        assertFalse(VideoDisplayPolicy.isLandscape(1080, 1920))
        assertFalse(VideoDisplayPolicy.isLandscape(1000, 1000))
    }

    @Test fun rotationSwapsAxes() {
        assertFalse(VideoDisplayPolicy.isLandscape(1920, 1080, 90))
        assertFalse(VideoDisplayPolicy.isLandscape(1920, 1080, 270))
        assertFalse(VideoDisplayPolicy.isLandscape(1920, 1080, -90))
        assertTrue(VideoDisplayPolicy.isLandscape(1920, 1080, 180))
        assertTrue(VideoDisplayPolicy.isLandscape(1080, 1920, 90))
    }

    @Test fun pixelAspectRatioApplies() {
        // Anamorphic 1440x1080 with 4:3 pixels displays 16:9.
        assertEquals(16f / 9f, VideoDisplayPolicy.displayAspect(1440, 1080, 0, 4f / 3f)!!, 0.001f)
        assertEquals(1f, VideoDisplayPolicy.displayAspect(500, 500, 0, 0f)!!, 0.001f)
    }

    @Test fun unknownSize() {
        assertNull(VideoDisplayPolicy.displayAspect(0, 0))
        assertFalse(VideoDisplayPolicy.isLandscape(0, 1080))
    }

    @Test fun rotateButton() {
        assertTrue(VideoDisplayPolicy.showRotateButton(videoLandscape = true, forcedLandscape = false))
        assertFalse(VideoDisplayPolicy.showRotateButton(videoLandscape = false, forcedLandscape = false))
        assertTrue(VideoDisplayPolicy.showRotateButton(videoLandscape = false, forcedLandscape = true))
        assertEquals(VideoDisplayPolicy.Orientation.LANDSCAPE, VideoDisplayPolicy.toggle(false))
        assertEquals(VideoDisplayPolicy.Orientation.FOLLOW_SYSTEM, VideoDisplayPolicy.toggle(true))
    }

    @Test fun cacheBudget() {
        val mb = 1024L * 1024
        assertEquals(384 * mb, VideoDisplayPolicy.cacheBytes(50_000 * mb))
        assertEquals(100 * mb, VideoDisplayPolicy.cacheBytes(1000 * mb))
        assertEquals(64 * mb, VideoDisplayPolicy.cacheBytes(100 * mb))
        assertEquals(64 * mb, VideoDisplayPolicy.cacheBytes(0))
    }

    @Test fun bufferPolicyIsSane() {
        assertTrue(VideoDisplayPolicy.BUFFER_FOR_PLAYBACK_MS <= VideoDisplayPolicy.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS)
        assertTrue(VideoDisplayPolicy.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS <= VideoDisplayPolicy.MIN_BUFFER_MS)
        assertTrue(VideoDisplayPolicy.MIN_BUFFER_MS <= VideoDisplayPolicy.MAX_BUFFER_MS)
        assertTrue(VideoDisplayPolicy.MAX_BUFFER_MS > 50_000) // more than media3's default
    }
}
