package com.music.bitchord.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.music.bitchord.ui.player.automix.MESH_CEILING
import com.music.bitchord.ui.player.automix.MESH_FLOOR
import com.music.bitchord.ui.player.automix.MESH_VIBRANCE

class ArtworkFadeCoverageTest {

    @Test
    fun heroFadeStartsAboveTitleAndEndsBeforeLyrics() {
        val bannerBottom = 440.dp
        val creditsBlockHeight = 76.dp // title + artist + playing-from
        val bannerEnd = bannerBottom + creditsBlockHeight
        val fraction = computeHeroFadeFraction(bannerEnd, creditsBlockHeight)
        val fadeStart = bannerEnd * (1f - fraction)
        assertEquals((bannerBottom - HERO_FADE_LEAD_IN).value, fadeStart.value, 0.5f)
        assertTrue("Fallback compact fade stays <= standard fallback", COMPACT_HERO_FADE_FRACTION <= HERO_FADE_FRACTION)
        assertEquals(HERO_FADE_FRACTION, computeHeroFadeFraction(0.dp, creditsBlockHeight), 0.0001f)
    }

    @Test
    fun heroFadeHandlesHiddenSongStatusWithoutOriginLine() {
        val bannerBottom = 440.dp
        val creditsOnly = 56.dp // portraitOriginHeight == 0.dp
        val bannerEnd = bannerBottom + creditsOnly
        val fraction = computeHeroFadeFraction(bannerEnd, creditsOnly)
        val fadeStart = bannerEnd * (1f - fraction)
        assertEquals((bannerBottom - HERO_FADE_LEAD_IN).value, fadeStart.value, 0.5f)
    }

    @Test
    fun heroFadeFallsBackWhenCreditsAreNotIncluded() {
        val bannerBottom = 440.dp
        val creditsBlockHeight = 76.dp
        assertEquals(
            HERO_FADE_FRACTION,
            computeHeroFadeFraction(bannerBottom, creditsBlockHeight, includeCredits = false),
            0.0001f,
        )
        assertEquals(
            COMPACT_HERO_FADE_FRACTION,
            computeHeroFadeFraction(
                bannerBottom,
                creditsBlockHeight,
                includeCredits = false,
                fallback = COMPACT_HERO_FADE_FRACTION,
            ),
            0.0001f,
        )
    }

    @Test
    fun artworkMeshLightnessAndVibranceKeepBrightCoversTrueToColor() {
        assertTrue("Mesh ceiling should stay luminous for bright covers", MESH_CEILING in 0.50f..0.65f)
        assertTrue("Mesh floor should keep dark covers dark", MESH_FLOOR in 0.03f..0.08f)
        assertTrue("Mesh vibrance should restore saturation lost to averaging", MESH_VIBRANCE in 1.25f..1.45f)
        assertTrue("Mesh ceiling must exceed floor", MESH_CEILING > MESH_FLOOR)
    }
}
