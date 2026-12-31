package com.music.bitchord.ui.screens.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailActionLayoutTest {

    // Approximate English ("Play" / "Shuffle") widths at [16, 14, 12.5, 11.5] sp
    private val enPlay = floatArrayOf(32f, 28f, 25f, 23f)
    private val enShuffle = floatArrayOf(54f, 47f, 42f, 39f)

    // Approximate German ("Wiedergabe" / "Zufallswiedergabe") widths at [16, 14, 12.5, 11.5] sp
    private val dePlay = floatArrayOf(82f, 72f, 64f, 59f)
    private val deShuffle = floatArrayOf(132f, 115f, 103f, 95f)

    @Test
    fun portraitKeepsStandardTierWithEqualWeightsAndIcons() {
        // 360 dp portrait minus HEADER_GUTTER * 2 (48 dp) = 312 dp
        val spec = resolveSideBySideActionPillSpec(
            availableWidthDp = 312f,
            playWidthsByTier = enPlay,
            shuffleWidthsByTier = enShuffle,
            hasDownloadAll = false,
        )
        assertEquals(ActionPillTier.STANDARD, spec.tier)
        assertEquals(0.5f, spec.playWeight, 0.001f)
        assertEquals(0.5f, spec.shuffleWeight, 0.001f)
        assertTrue(spec.showIcons)
    }

    @Test
    fun landscapeTwoPaneUsesCompactTierWithEqualWeightsAndIcons() {
        // 240 dp minimum pane minus 24 dp two-pane gutter = 216 dp
        val minPaneSpec = resolveSideBySideActionPillSpec(
            availableWidthDp = 216f,
            playWidthsByTier = enPlay,
            shuffleWidthsByTier = enShuffle,
            hasDownloadAll = false,
            buttonSizeDp = 42f,
        )
        assertEquals(ActionPillTier.COMPACT, minPaneSpec.tier)
        assertEquals(0.5f, minPaneSpec.playWeight, 0.001f)
        assertEquals(0.5f, minPaneSpec.shuffleWeight, 0.001f)
        assertTrue(minPaneSpec.showIcons)

        // Typical 265 dp pane minus 24 dp two-pane gutter = 241 dp
        val typicalSpec = resolveSideBySideActionPillSpec(
            availableWidthDp = 241f,
            playWidthsByTier = enPlay,
            shuffleWidthsByTier = enShuffle,
            hasDownloadAll = false,
            buttonSizeDp = 42f,
        )
        assertEquals(ActionPillTier.COMPACT, typicalSpec.tier)
        assertEquals(0.5f, typicalSpec.playWeight, 0.001f)
        assertTrue(typicalSpec.showIcons)
    }

    @Test
    fun proportionalSharingActivatesAtCompactBeforeShrinkingAndDropsIconsOnlyAtExtremeMinimum() {
        // German on 360 dp portrait (312 dp available): COMPACT fits proportionally (122 + 165 = 287 <= 304)
        // instead of shrinking unnecessarily to TIGHT.
        val germanPortrait = resolveSideBySideActionPillSpec(
            availableWidthDp = 312f,
            playWidthsByTier = dePlay,
            shuffleWidthsByTier = deShuffle,
            hasDownloadAll = false,
        )
        assertEquals(ActionPillTier.COMPACT, germanPortrait.tier)
        assertTrue(germanPortrait.shuffleWeight > germanPortrait.playWeight)
        assertTrue(germanPortrait.playWeight in 0.35f..0.65f)
        assertEquals(1f, germanPortrait.playWeight + germanPortrait.shuffleWeight, 0.001f)
        assertTrue(germanPortrait.showIcons)

        // 240 dp pane (216 dp available) + 42 dp Download All (English): TIGHT fits equally with icons
        val withDownload = resolveSideBySideActionPillSpec(
            availableWidthDp = 216f,
            playWidthsByTier = enPlay,
            shuffleWidthsByTier = enShuffle,
            hasDownloadAll = true,
            buttonSizeDp = 42f,
        )
        assertEquals(ActionPillTier.TIGHT, withDownload.tier)
        assertEquals(0.5f, withDownload.playWeight, 0.001f)
        assertTrue(withDownload.showIcons)

        // Extreme case: German on 240 dp pane (216 dp available) -> drops icons at MINIMUM to reclaim 36 dp
        val germanNarrowPane = resolveSideBySideActionPillSpec(
            availableWidthDp = 216f,
            playWidthsByTier = dePlay,
            shuffleWidthsByTier = deShuffle,
            hasDownloadAll = false,
            buttonSizeDp = 42f,
        )
        assertEquals(ActionPillTier.MINIMUM, germanNarrowPane.tier)
        assertFalse(germanNarrowPane.showIcons)
        assertTrue(germanNarrowPane.shuffleWeight > germanNarrowPane.playWeight)
        assertEquals(1f, germanNarrowPane.playWeight + germanNarrowPane.shuffleWeight, 0.001f)
    }

    @Test
    fun onlineAlbumThreeButtonRowFitsPlayCleanlyInNarrowLandscapeAndStandardInPortrait() {
        val portraitTier = resolveSingleActionPillTier(
            availableWidthDp = 312f,
            labelWidthsByTier = enPlay,
            sideButtonCount = 2,
            buttonSizeDp = 50f,
        )
        assertEquals(ActionPillTier.STANDARD, portraitTier)

        // 240 dp two-pane left column minus 24 dp gutter = 216 dp with two 42 dp circles
        val narrowLandscapeTier = resolveSingleActionPillTier(
            availableWidthDp = 216f,
            labelWidthsByTier = enPlay,
            sideButtonCount = 2,
            buttonSizeDp = 42f,
        )
        assertEquals(ActionPillTier.COMPACT, narrowLandscapeTier)
    }
}
