package com.music.bitchord.ui.receipt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ReceiptPaperTest {

    @Test
    fun `paper and print plans are deterministic for one sheet seed`() {
        val seed = 0x5EED1234L
        assertEquals(buildPaperPlan(seed, ReceiptTheme.CLASSIC), buildPaperPlan(seed, ReceiptTheme.CLASSIC))
        assertEquals(buildPaperPlan(seed, ReceiptTheme.VINTAGE), buildPaperPlan(seed, ReceiptTheme.VINTAGE))
        assertEquals(buildPrintPlan(seed), buildPrintPlan(seed))
        for (role in listOf("title", "row", "total", "footer")) {
            assertEquals(printInkFor(seed, role, 3), printInkFor(seed, role, 3))
        }
    }

    @Test
    fun `different sheet seeds produce different paper and print`() {
        assertNotEquals(
            buildPaperPlan(111L, ReceiptTheme.CLASSIC),
            buildPaperPlan(222L, ReceiptTheme.CLASSIC),
        )
        assertNotEquals(buildPrintPlan(111L), buildPrintPlan(222L))
        assertNotEquals(printInkFor(111L, "row", 1), printInkFor(222L, "row", 1))
        assertNotEquals(printInkFor(111L, "row", 1), printInkFor(111L, "row", 2))
    }

    @Test
    fun `paper plan stays inside its visual bounds and only Vintage has stains`() {
        for (seed in 1L..200L) {
            val classic = buildPaperPlan(seed, ReceiptTheme.CLASSIC)
            val vintage = buildPaperPlan(seed, ReceiptTheme.VINTAGE)
            for (plan in listOf(classic, vintage)) {
                assertTrue(plan.cropShiftX in 0f..1f)
                assertTrue(plan.cropShiftY in 0f..1f)
                assertTrue(abs(plan.toneDelta) <= 0.018f)
                assertTrue(plan.folds.size in 2..3)
                assertEquals(plan.folds.map { it.position }.sorted(), plan.folds.map { it.position })
                plan.folds.forEach { fold ->
                    assertTrue(fold.position in 0.10f..0.90f)
                    assertTrue(abs(fold.tilt) <= 0.012f)
                    assertTrue(fold.strength in 0.55f..1.0f)
                }
                assertTrue(plan.verticalCrease.position in 0.18f..0.82f)
                assertTrue(abs(plan.verticalCrease.tilt) <= 0.003f)
                assertTrue(plan.verticalCrease.strength in 0.35f..0.70f)
            }
            // Toggling Classic/Vintage on one sheet must keep the same base paper and folds.
            assertEquals(classic, vintage.copy(stains = emptyList()))
            assertTrue(classic.stains.isEmpty())
            assertTrue(vintage.stains.size in 1..2)
            vintage.stains.forEach { stain ->
                assertTrue(stain.x in 0.18f..0.82f)
                assertTrue(stain.y in 0.20f..0.88f)
                assertTrue(stain.radius in 0.09f..0.21f)
                assertTrue(stain.alpha in 0.025f..0.050f)
            }
        }
    }

    @Test
    fun `print wear and line ink stay subtle enough to keep text legible`() {
        assertTrue(MAX_LINE_JITTER_X <= 0.55f)
        assertTrue(MAX_LINE_JITTER_Y <= 0.45f)
        assertTrue(MIN_LINE_INK_ALPHA >= 0.90f)
        assertTrue(MAX_FADE_BAND_ALPHA <= 0.06f)
        assertTrue(MAX_HEAD_STREAK_ALPHA <= 0.04f)

        for (seed in 1L..200L) {
            val print = buildPrintPlan(seed)
            assertTrue(print.fadeBands.size in 2..3)
            assertEquals(print.fadeBands.map { it.position }.sorted(), print.fadeBands.map { it.position })
            print.fadeBands.forEach { band ->
                assertTrue(band.position in 0.14f..0.86f)
                assertTrue(band.height in 0.018f..0.048f)
                assertTrue(band.alpha in MIN_FADE_BAND_ALPHA..MAX_FADE_BAND_ALPHA)
            }
            assertTrue(print.headStreak.position in 0.08f..0.92f)
            assertTrue(print.headStreak.width in 0.0015f..0.005f)
            assertTrue(print.headStreak.alpha in MIN_HEAD_STREAK_ALPHA..MAX_HEAD_STREAK_ALPHA)

            for (role in listOf("title", "subtitle", "order", "date", "column-header", "row", "total", "footer")) {
                for (index in 0..25) {
                    val ink = printInkFor(seed, role, index)
                    assertTrue(abs(ink.offsetX) <= MAX_LINE_JITTER_X)
                    assertTrue(abs(ink.offsetY) <= MAX_LINE_JITTER_Y)
                    assertTrue(ink.alpha in MIN_LINE_INK_ALPHA..MAX_LINE_INK_ALPHA)
                }
            }
        }
    }
}
