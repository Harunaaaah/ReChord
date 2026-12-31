package com.music.bitchord.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollMotionMathTest {

    @Test
    fun `edge fade fraction stays strictly inside page gutter and clamps narrow widths`() {
        assertEquals(0f, resolveHorizontalEdgeFadeFraction(0f, 400f), 0.0001f)
        assertEquals(0f, resolveHorizontalEdgeFadeFraction(14f, 0f), 0.0001f)

        val normal = resolveHorizontalEdgeFadeFraction(HORIZONTAL_EDGE_FADE_WIDTH.value, 400f)
        assertEquals(14f / 400f, normal, 0.0001f)
        assertTrue(
            "Leading fade (${HORIZONTAL_EDGE_FADE_WIDTH}) must stay inside PAGE_GUTTER ($PAGE_GUTTER) so snapped cards remain 100% opaque",
            HORIZONTAL_EDGE_FADE_WIDTH < PAGE_GUTTER,
        )

        val clamped = resolveHorizontalEdgeFadeFraction(100f, 120f)
        assertEquals(0.25f, clamped, 0.0001f)
    }

    @Test
    fun `artist hero parallax drifts smoothly with zero top gap and disables under reduceAnimation`() {
        assertEquals(0f, resolveArtistHeroParallaxPx(0, 0, 600f, reduceAnimation = false), 0.0001f)
        assertEquals(0f, resolveArtistHeroParallaxPx(0, -10, 600f, reduceAnimation = false), 0.0001f)

        val mid = resolveArtistHeroParallaxPx(0, 200, 600f, reduceAnimation = false)
        assertEquals(200f * ARTIST_HERO_PARALLAX_FACTOR, mid, 0.0001f)
        // Outer container sits at -200px; inner counter-shift +mid keeps artwork top <= 0 (no top gap).
        assertTrue(-200f + mid <= 0f)

        val maxClamped = resolveArtistHeroParallaxPx(0, 900, 600f, reduceAnimation = false)
        assertEquals(600f * ARTIST_HERO_PARALLAX_FACTOR, maxClamped, 0.0001f)

        assertEquals(0f, resolveArtistHeroParallaxPx(1, 50, 600f, reduceAnimation = false), 0.0001f)
        assertEquals(0f, resolveArtistHeroParallaxPx(0, 200, 600f, reduceAnimation = true), 0.0001f)
    }

    @Test
    fun `carousel lead scale peaks at start edge, eases off-lead, and stays flat under reduceAnimation`() {
        assertEquals(1f, resolveCarouselLeadScale(0, 300, reduceAnimation = false), 0.0001f)
        assertEquals(0.98f, resolveCarouselLeadScale(150, 300, reduceAnimation = false), 0.0001f)
        assertEquals(CAROUSEL_OFF_LEAD_SCALE, resolveCarouselLeadScale(300, 300, reduceAnimation = false), 0.0001f)
        assertEquals(CAROUSEL_OFF_LEAD_SCALE, resolveCarouselLeadScale(-450, 300, reduceAnimation = false), 0.0001f)
        assertEquals(1f, resolveCarouselLeadScale(150, 0, reduceAnimation = false), 0.0001f)
        assertEquals(1f, resolveCarouselLeadScale(300, 300, reduceAnimation = true), 0.0001f)
    }
}
