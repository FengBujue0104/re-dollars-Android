package mk.ry.redollars.ui.chat

import mk.ry.redollars.ui.common.PopupReduction
import mk.ry.redollars.ui.common.popupPixels
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassSurfaceTest {
    @Test fun onlyDarkInlineBarsKeepElevation() {
        assertFalse(useGlassShadow(light = true, popup = false))
        assertFalse(useGlassShadow(light = true, popup = true))
        assertFalse(useGlassShadow(light = false, popup = true))
        assertTrue(useGlassShadow(light = false, popup = false))
    }

    @Test fun reducedBackdropCoversOddSizesWithoutOvershootingByAWholeSample() {
        for (size in 1..4096) {
            val drawn = popupPixels(size) * PopupReduction
            assertTrue(drawn - size in 0 until PopupReduction)
        }
    }
}
