package mk.ry.redollars

import android.content.ContextWrapper
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import mk.ry.redollars.data.DisplaySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    private val values = mutableMapOf<String, Any?>("show_other_avatars" to false)
    private val context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            assertEquals("display_prefs", name)
            val editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { self, m, args ->
                when (m.name) {
                    "putBoolean", "putString" -> self.also { values[args[0] as String] = args[1] }
                    "apply" -> null
                    else -> error(m.name)
                }
            }
            return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, args ->
                when (m.name) {
                    "getString", "getBoolean" -> values[args[0]] ?: args[1]
                    "edit" -> editor
                    else -> error(m.name)
                }
            } as SharedPreferences
        }
    }

    @Test fun upgradeKeepsPreviousLook() {
        val prefs = DisplaySettings(context).prefs.value
        assertTrue(prefs.monet)
        assertFalse(prefs.liquidGlass)
        assertFalse(prefs.showOtherAvatars)
    }

    @Test fun linkCardsAndAutomaticMediaAreIndependentAndPersistent() {
        assertTrue(DisplaySettings(context).prefs.value.showLinkPreviews)
        for (show in listOf(false, true)) for (media in listOf(false, true)) {
            DisplaySettings(context).update { it.copy(showLinkPreviews = show) }
            DisplaySettings(context).update { it.copy(autoLoadMediaPreviews = media) }
            val restored = DisplaySettings(context).prefs.value
            assertEquals(show, restored.showLinkPreviews)
            assertEquals(media, restored.autoLoadMediaPreviews)
            assertFalse(restored.showOtherAvatars)
        }
    }

    @Test fun allCombinationsSurviveRestartWithoutChangingAvatarSetting() {
        for (monet in listOf(true, false)) for (glass in listOf(true, false)) {
            DisplaySettings(context).update { it.copy(monet = monet) }
            DisplaySettings(context).update { it.copy(liquidGlass = glass) }
            val restored = DisplaySettings(context).prefs.value
            assertEquals(monet, restored.monet)
            assertEquals(glass, restored.liquidGlass)
            assertFalse(restored.showOtherAvatars)
        }
    }
}
