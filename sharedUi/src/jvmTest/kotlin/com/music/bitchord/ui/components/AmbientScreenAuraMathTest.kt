package com.music.bitchord.ui.components

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import com.music.bitchord.ui.theme.isAmoledScheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AmbientScreenAuraMathTest {

    @Test
    fun scrollAlphaFadesContinuouslyAcrossShortLeadingItemsWithoutPop() {
        val prefix = intArrayOf(72, 120)
        assertEquals(1f, ambientAuraScrollAlpha(0, 0, 260f, prefix), 0.0001f)
        // Crossing the boundary from item 0 (height 72) into item 1 (offset 0) must be continuous.
        val endOfItem0 = ambientAuraScrollAlpha(0, 72, 260f, prefix)
        val startOfItem1 = ambientAuraScrollAlpha(1, 0, 260f, prefix)
        assertEquals(endOfItem0, startOfItem1, 0.0001f)
        assertTrue(startOfItem1 > 0.75f, "Aura must still be visible right after a short 72px header")
        // Halfway through fade distance (72 + 58 = 130 / 260 = 0.5)
        assertEquals(0.5f, ambientAuraScrollAlpha(1, 58, 260f, prefix), 0.001f)
        // Fully faded by 260px (72 + 120 + 68 = 260)
        assertEquals(0f, ambientAuraScrollAlpha(2, 68, 260f, prefix), 0.0001f)
        assertEquals(0f, ambientAuraScrollAlpha(5, 0, 260f, prefix), 0.0001f)
    }

    @Test
    fun neutralCoverFallsBackToAccentAndMonochromeIdleIsTransparent() {
        val brandAccent = Color(0xFFA78BFA)
        val paleOffWhite = 0xFFFFFDFB.toInt()
        val pureGray = 0xFF808080.toInt()

        assertEquals(
            brandAccent,
            resolveAmbientAuraPrimary(paleOffWhite, brandAccent, isMonochrome = false, isDark = true),
        )
        assertEquals(
            brandAccent,
            resolveAmbientAuraPrimary(pureGray, brandAccent, isMonochrome = false, isDark = true),
        )
        assertEquals(
            Color.Transparent,
            resolveAmbientAuraPrimary(null, Color.White, isMonochrome = true, isDark = true),
        )
        val vivid = resolveAmbientAuraPrimary(0xFF1DB954.toInt(), brandAccent, isMonochrome = false, isDark = true)
        assertTrue(vivid != Color.Transparent && vivid != brandAccent)
    }

    @Test
    fun isAmoledSchemeDistinguishesTrueAmoledFromNonReChordDarkScheme() {
        val nonReChordDark = darkColorScheme(background = Color.Black, surface = Color(0xFF0D0D0F))
        val trueAmoled = darkColorScheme(background = Color.Black, surface = Color.Black)
        assertFalse(nonReChordDark.isAmoledScheme())
        assertTrue(trueAmoled.isAmoledScheme())
    }
}
