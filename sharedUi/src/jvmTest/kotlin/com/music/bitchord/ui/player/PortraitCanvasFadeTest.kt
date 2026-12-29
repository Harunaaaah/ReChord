package com.music.bitchord.ui.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.music.bitchord.ui.player.layouts.standard.computePortraitCanvasFade

class PortraitCanvasFadeTest {

    @Test
    fun appleThreeByFourClip_matchesStaticHeroFrameAndFadeStart() {
        // 20:9 phone (1080x2400) where a 3:4 clip (1440px tall) extends below heroHeight (1400px).
        val heroFade = 0.21f
        val fade = computePortraitCanvasFade(
            aspect = 0.75f,
            viewWidthPx = 1080f,
            viewHeightPx = 2400f,
            heroHeightPx = 1400f,
            heroFadeFraction = heroFade,
            compactPortrait = false,
        )
        assertTrue(fade.trimmed)
        assertEquals(1400f, fade.fadeEndPx, 0.01f)
        assertEquals(heroFade, fade.fadeFraction, 0.0001f)
        val expectedFadeStartPx = 1400f * (1f - heroFade)
        assertEquals(expectedFadeStartPx, fade.fadeEndPx * (1f - fade.fadeFraction), 0.1f)
    }

    @Test
    fun tallNineBySixteenClip_keepsFullHeightAndOriginalFadePixels() {
        val fade = computePortraitCanvasFade(
            aspect = 9f / 16f,
            viewWidthPx = 1080f,
            viewHeightPx = 2400f,
            heroHeightPx = 1400f,
            heroFadeFraction = HERO_FADE_FRACTION,
            compactPortrait = false,
        )
        val expectedRawBottom = 1080f / (9f / 16f) // 1920f
        assertFalse(fade.trimmed)
        assertEquals(expectedRawBottom, fade.fadeEndPx, 0.01f)
        assertEquals(1400f * HERO_FADE_FRACTION / expectedRawBottom, fade.fadeFraction, 0.0001f)
    }

    @Test
    fun threeByFourOnTallNarrowViewport_keepsFullSoftFeatherNearFadeStart() {
        // Narrow viewport where rawBottom (892 / 0.75 = 1189.3px) sits just 4px below
        // heroHeight * (1 - heroFade) (1185px). The feather must stay full-height, not 4px.
        val heroFade = 0.21f
        val fade = computePortraitCanvasFade(
            aspect = 0.75f,
            viewWidthPx = 892f,
            viewHeightPx = 2400f,
            heroHeightPx = 1500f,
            heroFadeFraction = heroFade,
            compactPortrait = false,
        )
        val expectedRawBottom = 892f / 0.75f
        val expectedFeatherPx = 1500f * heroFade // 315px
        assertFalse(fade.trimmed)
        assertEquals(expectedRawBottom, fade.fadeEndPx, 0.01f)
        assertEquals(expectedFeatherPx, fade.fadeEndPx * fade.fadeFraction, 0.5f)
    }

    @Test
    fun compactPortrait_matchesCompactHeroFadeFraction() {
        val fade = computePortraitCanvasFade(
            aspect = 0.75f,
            viewWidthPx = 720f,
            viewHeightPx = 1280f,
            heroHeightPx = 760f,
            heroFadeFraction = COMPACT_HERO_FADE_FRACTION,
            compactPortrait = true,
        )
        assertTrue(fade.trimmed)
        assertEquals(760f, fade.fadeEndPx, 0.01f)
        assertEquals(COMPACT_HERO_FADE_FRACTION, fade.fadeFraction, 0.0001f)
    }

    @Test
    fun squareLandscapeOrUnmeasured_returnsZeroFade() {
        val square = computePortraitCanvasFade(1f, 1080f, 2400f, 1180f, HERO_FADE_FRACTION)
        val landscape = computePortraitCanvasFade(16f / 9f, 1080f, 2400f, 1180f, HERO_FADE_FRACTION)
        val unmeasured = computePortraitCanvasFade(0.75f, 0f, 2400f, 1180f, HERO_FADE_FRACTION)
        assertEquals(0f, square.fadeEndPx, 0.001f)
        assertEquals(0f, landscape.fadeEndPx, 0.001f)
        assertEquals(0f, unmeasured.fadeEndPx, 0.001f)
    }
}
