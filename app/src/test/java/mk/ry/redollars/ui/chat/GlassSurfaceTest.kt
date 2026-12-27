package mk.ry.redollars.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassSurfaceTest {
    @Test fun onlyDarkInlineBarsKeepElevation() {
        assertFalse(useGlassShadow(light = true))
        assertTrue(useGlassShadow(light = false))
    }
}
