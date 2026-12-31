package com.music.bitchord.ui.screens.detail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailActionLayoutTest {

    @Test
    fun stacksPlayAndShuffleInLandscapeTwoPaneLeftColumn() {
        // English "Shuffle" (~54 dp at 1.0x) on 2-pane landscape left widths after 48 dp gutter
        assertTrue(shouldStackReleaseActionPills(availableWidthDp = 192f, maxLabelWidthDp = 54f, hasDownloadAll = false))
        assertTrue(shouldStackReleaseActionPills(availableWidthDp = 237f, maxLabelWidthDp = 54f, hasDownloadAll = false))
        assertTrue(shouldStackReleaseActionPills(availableWidthDp = 270f, maxLabelWidthDp = 54f, hasDownloadAll = false))
    }

    @Test
    fun keepsSideBySideOnStandardPortraitAndWideCompactLocalHeader() {
        // 360 dp portrait minus 48 dp gutter = 312 dp -> 75 dp text space >= 58 dp -> side-by-side
        assertFalse(shouldStackReleaseActionPills(availableWidthDp = 312f, maxLabelWidthDp = 54f, hasDownloadAll = false))
        // 412 dp portrait minus 48 dp gutter = 364 dp -> fits with Download All too
        assertFalse(shouldStackReleaseActionPills(availableWidthDp = 364f, maxLabelWidthDp = 54f, hasDownloadAll = true))
        // Compact horizontal local header (420 dp max width, 42 dp buttons) with Download All fits side-by-side
        assertFalse(
            shouldStackReleaseActionPills(
                availableWidthDp = 420f,
                maxLabelWidthDp = 54f,
                hasDownloadAll = true,
                buttonSizeDp = 42f,
            ),
        )
    }

    @Test
    fun stacksForLongLocalizedLabelsLargeFontScalesAndTightDownloadAll() {
        // German "Zufallswiedergabe" (~132 dp) on 360 dp portrait (312 dp available) -> stacks cleanly
        assertTrue(shouldStackReleaseActionPills(availableWidthDp = 312f, maxLabelWidthDp = 132f, hasDownloadAll = false))
        // Russian "Перемешать" (~96 dp) on 360 dp portrait -> stacks cleanly
        assertTrue(shouldStackReleaseActionPills(availableWidthDp = 312f, maxLabelWidthDp = 96f, hasDownloadAll = false))
        // English at 1.5x font scale (~81 dp) on 360 dp portrait -> stacks cleanly
        assertTrue(shouldStackReleaseActionPills(availableWidthDp = 312f, maxLabelWidthDp = 81f, hasDownloadAll = false))
        // 360 dp portrait with 50 dp Download All button -> only 43 dp text space < 58 dp -> stacks cleanly
        assertTrue(shouldStackReleaseActionPills(availableWidthDp = 312f, maxLabelWidthDp = 54f, hasDownloadAll = true))
    }
}
