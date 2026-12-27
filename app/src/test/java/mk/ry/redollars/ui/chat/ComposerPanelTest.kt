package mk.ry.redollars.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Logic for the composer smiley/attach panel: it must never share a frame
 * with the IME, and its height must be capped so the Scaffold bottom bar
 * cannot exceed the window (the 1.5.0 crash path).
 */
class ComposerPanelTest {
    @Test
    fun narrowScreenWithImeKeepsOneEditableLineBelowTheHeader() {
        // 320 x 568 dp, density 2. IME + glass + status + row padding leave 447 px.
        val field = composerHeightLimit(available = 447, header = 280, minimum = 112, gap = 96)
        assertEquals(112, field)
        assertTrue(field + 280 <= 447)
    }

    @Test
    fun enoughSpaceKeepsRoomForMessagesAndAnExpandedDraft() {
        assertEquals(624, composerHeightLimit(available = 1000, header = 280, minimum = 112, gap = 96))
        assertEquals(728, composerHeightLimit(available = 1000, header = 176, minimum = 112, gap = 96))
    }

    @Test
    fun collapsedViewportNeverPassesImpossibleConstraints() {
        assertEquals(0, composerHeightLimit(available = 0, header = 280, minimum = 112, gap = 96))
        assertEquals(80, composerHeightLimit(available = 80, header = 280, minimum = 112, gap = 96))
    }

    @Test
    fun panelHiddenWhileImeVisibleEvenIfRequested() {
        assertFalse(composerPanelVisible(requested = true, imeVisible = true))
        assertFalse(composerPanelVisible(requested = false, imeVisible = true))
        assertFalse(composerPanelVisible(requested = false, imeVisible = false))
    }

    @Test
    fun panelShownOnlyWhenRequestedAndImeHidden() {
        assertTrue(composerPanelVisible(requested = true, imeVisible = false))
    }

    @Test
    fun heightIsZeroWhileImeVisible() {
        assertEquals(
            0,
            composerPanelHeightPx(
                windowHeightPx = 2400,
                imeHeightPx = 800,
                reservedChromePx = 800,
                preferredPanelPx = 720,
                imeVisible = true,
            ),
        )
    }

    @Test
    fun heightCapsToRemainingSpace() {
        // 2000 window - 0 ime - 1400 chrome = 600 remaining, preferred 720 -> 600
        assertEquals(
            600,
            composerPanelHeightPx(
                windowHeightPx = 2000,
                imeHeightPx = 0,
                reservedChromePx = 1400,
                preferredPanelPx = 720,
                imeVisible = false,
            ),
        )
    }

    @Test
    fun heightUsesPreferredWhenThereIsRoom() {
        assertEquals(
            720,
            composerPanelHeightPx(
                windowHeightPx = 2400,
                imeHeightPx = 0,
                reservedChromePx = 800,
                preferredPanelPx = 720,
                imeVisible = false,
            ),
        )
    }

    @Test
    fun heightIsZeroWhenChromePlusImeExceedsWindow() {
        // The 1.5.0 overflow case: mini bar + composer + preferred panel + IME
        // would exceed the screen if the panel were still composed.
        assertEquals(
            0,
            composerPanelHeightPx(
                windowHeightPx = 1600,
                imeHeightPx = 900,
                reservedChromePx = 800,
                preferredPanelPx = 720,
                imeVisible = false,
            ),
        )
    }

    @Test
    fun heightIsZeroForNonPositivePreferredOrRemaining() {
        assertEquals(
            0,
            composerPanelHeightPx(
                windowHeightPx = 100,
                imeHeightPx = 0,
                reservedChromePx = 100,
                preferredPanelPx = 720,
                imeVisible = false,
            ),
        )
        assertEquals(
            0,
            composerPanelHeightPx(
                windowHeightPx = 2000,
                imeHeightPx = 0,
                reservedChromePx = 800,
                preferredPanelPx = 0,
                imeVisible = false,
            ),
        )
    }
}
