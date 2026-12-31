package com.music.bitchord.ui.components.glass

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GlassTwoPaneLayoutTest {

    @Test
    fun portraitPhonesFoldOuterAndUprightTabletsStayPortrait() {
        // Standard portrait phone (390x844, aspect 0.46)
        assertEquals(ReChordWindowClass.PORTRAIT, resolveReChordWindowClass(390f, 844f))
        assertFalse(resolveLandscapePlayerAvailable(390f, 844f))
        assertFalse(resolveSideBySideChrome(390f, 844f))

        // Samsung Z Fold narrow outer cover (344x840, aspect 0.41)
        assertEquals(ReChordWindowClass.PORTRAIT, resolveReChordWindowClass(344f, 840f))
        assertFalse(resolveLandscapePlayerAvailable(344f, 840f))

        // Upright tall tablet (800x1280, aspect 0.625 < 0.82)
        assertEquals(ReChordWindowClass.PORTRAIT, resolveReChordWindowClass(800f, 1280f))
        assertFalse(resolveLandscapePlayerAvailable(800f, 1280f))
        assertFalse(resolveSideBySideChrome(800f, 1280f))

        // Very narrow split window (< 340dp) stays portrait
        assertEquals(ReChordWindowClass.PORTRAIT, resolveReChordWindowClass(300f, 320f))
    }

    @Test
    fun galaxyZFlipOuterCoversGetCompactShortWithLandscapePlayerAndSinglePaneBrowse() {
        // Galaxy Z Flip 5/6/7 outer cover (720x748 @ 320dpi ≈ 360x374dp, aspect 0.96, w < h!)
        val flip360 = resolveReChordWindowClass(360f, 374f)
        assertEquals(ReChordWindowClass.COMPACT_SHORT, flip360)
        assertTrue(flip360.isLandscapePlayer)
        assertTrue(flip360.useLandscapeDensity)
        assertTrue(flip360.isCompactHeight)
        assertFalse(flip360.isTwoPane)
        assertFalse(resolveSideBySideChrome(360f, 374f))

        // Square outer cover (412x412dp, aspect 1.00)
        val flipSquare = resolveReChordWindowClass(412f, 412f)
        assertEquals(ReChordWindowClass.COMPACT_SHORT, flipSquare)
        assertTrue(flipSquare.isLandscapePlayer)
        assertFalse(flipSquare.isTwoPane)

        // Compact DAP (560x360dp): compact single-pane browsing, side-by-side chrome + landscape player
        val compactDap = resolveReChordWindowClass(560f, 360f)
        assertEquals(ReChordWindowClass.COMPACT_SHORT, compactDap)
        assertTrue(compactDap.isLandscapePlayer)
        assertTrue(resolveSideBySideChrome(560f, 360f))
        assertFalse(compactDap.isTwoPane)
    }

    @Test
    fun landscapePhonesWideDapsAndCarGetTwoPaneCompact() {
        for ((w, h) in listOf(844f to 390f, 640f to 360f, 800f to 440f)) {
            val wc = resolveReChordWindowClass(w, h)
            assertEquals(ReChordWindowClass.TWO_PANE_COMPACT, wc, "Expected TWO_PANE_COMPACT for ${w}x$h")
            assertTrue(wc.isTwoPane)
            assertTrue(wc.isLandscapePlayer)
            assertTrue(wc.isCompactHeight)
            assertTrue(resolveSideBySideChrome(w, h))
        }
    }

    @Test
    fun samsungZFoldInnerAndLandscapeTabletsGetTwoPaneExpanded() {
        // Samsung Galaxy Z Fold 6/7/8 unfolded inner (width < height, aspect 0.84 - 0.91 >= 0.82!)
        for ((w, h) in listOf(690f to 820f, 707f to 823f, 740f to 810f, 1280f to 800f, 1280f to 720f)) {
            val wc = resolveReChordWindowClass(w, h)
            assertEquals(ReChordWindowClass.TWO_PANE_EXPANDED, wc, "Expected TWO_PANE_EXPANDED for ${w}x$h")
            assertTrue(wc.isTwoPane)
            assertTrue(wc.isLandscapePlayer)
            assertFalse(wc.isCompactHeight)
            assertTrue(resolveSideBySideChrome(w, h))
        }
    }

    @Test
    fun twoPaneLayoutSpecComputesBoundedWidthsAndHandlesNonFiniteInputs() {
        val foldInner = resolveTwoPaneLayoutSpec(707f, 823f, startFraction = 0.36f, minStartDp = 240f, maxStartDp = 340f)
        assertTrue(foldInner.isTwoPane)
        assertTrue(foldInner.startWidthDp in 240f..340f)
        assertEquals(707f - foldInner.startWidthDp - 1f, foldInner.endWidthDp, 0.01f)

        // Tight 600-679dp two-pane drops minStartDp down to 220dp so end pane stays roomy
        val tightCar = resolveTwoPaneLayoutSpec(640f, 360f, startFraction = 0.36f, minStartDp = 240f, maxStartDp = 340f)
        assertTrue(tightCar.isTwoPane)
        assertTrue(tightCar.startWidthDp in 220f..320f)
        assertTrue(tightCar.endWidthDp >= 319f)

        // Portrait & NaN fall back cleanly to single pane
        assertFalse(resolveTwoPaneLayoutSpec(390f, 844f).isTwoPane)
        assertEquals(ReChordWindowClass.PORTRAIT, resolveReChordWindowClass(Float.NaN, 800f))
        assertEquals(ReChordWindowClass.PORTRAIT, resolveReChordWindowClass(0f, 800f))
        assertFalse(resolveSideBySideChrome(Float.POSITIVE_INFINITY, 400f))

        // forceTwoPane locks outer/inner callers to a single boundary decision without rounding drift
        assertTrue(resolveTwoPaneLayoutSpec(599.5f, 390f, forceTwoPane = true).isTwoPane)
        assertFalse(resolveTwoPaneLayoutSpec(844f, 390f, forceTwoPane = false).isTwoPane)
    }

    @Test
    fun chromeModeRoutesShortLandscapeAndWideTabletsToLeftRailAndFoldsToBottomSideBySide() {
        // Portrait phones, Flip outer covers, upright tablets, and invalid sizes stay BOTTOM_STACKED
        for ((w, h) in listOf(390f to 844f, 344f to 840f, 360f to 374f, 412f to 412f, 800f to 1280f, Float.NaN to 400f, 0f to 400f)) {
            assertEquals(ReChordChromeMode.BOTTOM_STACKED, resolveReChordChromeMode(w, h), "Expected BOTTOM_STACKED for ${w}x$h")
        }

        // Tall-square unfolded Folds (Z Fold 6/7/8, vivo X Fold, OPPO Find N) keep BOTTOM_SIDE_BY_SIDE
        for ((w, h) in listOf(690f to 820f, 707f to 823f, 740f to 810f, 760f to 760f)) {
            val mode = resolveReChordChromeMode(w, h)
            assertEquals(ReChordChromeMode.BOTTOM_SIDE_BY_SIDE, mode, "Expected BOTTOM_SIDE_BY_SIDE for ${w}x$h")
            assertFalse(mode.usesLeftRail)
            assertTrue(resolveSideBySideChrome(w, h))
        }

        // Landscape phones, DAPs, Car head units, and wide landscape tablets use LEFT_RAIL_TOP_MINIPLAYER
        for ((w, h) in listOf(560f to 360f, 640f to 360f, 720f to 360f, 853f to 411f, 800f to 480f, 1280f to 800f, 900f to 600f)) {
            val mode = resolveReChordChromeMode(w, h)
            assertEquals(ReChordChromeMode.LEFT_RAIL_TOP_MINIPLAYER, mode, "Expected LEFT_RAIL_TOP_MINIPLAYER for ${w}x$h")
            assertTrue(mode.usesLeftRail)
            assertTrue(resolveSideBySideChrome(w, h))
        }
    }
}
