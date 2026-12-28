package com.music.bitchord.playback.audio.bitperfect.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsbLossSummaryTest {
    private val losses = UsbLossSummary()

    @Test
    fun withoutALossThereIsNothingToReport() {
        assertNull(losses.due(0, 0))
        assertNull(losses.due(60_000, 0))
        assertNull(losses.finish(120_000, 0))
    }

    @Test
    fun aSingleLossIsReportedAtTheNextCheck() {
        losses.lost(1_000)
        assertEquals("events=1 frames=5 over=0s medianGapMs=-", losses.due(1_250, 5).toString())
        assertNull(losses.due(1_500, 5))
        assertNull(losses.due(60_000, 5))
    }

    @Test
    fun aBurstBecomesOneLinePerWindow() {
        losses.lost(0)
        assertEquals(UsbLossSummary.Report(1, 6, 0, null), losses.due(0, 6))
        repeat(100) { losses.lost(17L * (it + 1)) }
        assertNull(losses.due(9_999, 606))
        assertEquals(UsbLossSummary.Report(100, 600, 9_983, 17), losses.due(10_000, 606))
        assertNull("told once", losses.due(20_000, 606))
    }

    @Test
    fun aLossAfterAQuietSpellIsReportedAtTheNextCheck() {
        losses.lost(0)
        losses.due(0, 5)
        losses.lost(30_000)
        assertEquals(UsbLossSummary.Report(1, 7, 250, 30_000), losses.due(30_250, 12))
    }

    @Test
    fun theRestIsReportedWhenTheStreamEnds() {
        losses.lost(0)
        losses.due(0, 5)
        losses.lost(100)
        losses.lost(300)
        assertEquals(UsbLossSummary.Report(2, 10, 900, 200), losses.finish(1_000, 15))
        assertNull(losses.finish(1_100, 15))
    }

    /** A pause or a change of format cuts transfers that held only silence. */
    @Test
    fun silenceTheDacDidNotTakeIsNoLoss() {
        losses.lost(1_000)
        assertNull(losses.due(1_250, 0))
        losses.lost(5_000)
        assertNull(losses.finish(5_100, 0))
    }

    @Test
    fun aLossRightAfterSilenceIsReportedAtOnce() {
        losses.lost(1_000)
        assertNull(losses.due(1_250, 0))
        losses.lost(1_300)
        assertEquals(UsbLossSummary.Report(1, 48, 200, null), losses.due(1_500, 48))
    }

    @Test
    fun silenceAndAudioInOneCheckGiveOneLineWithTheAudioFrames() {
        losses.lost(1_000)
        losses.lost(1_100)
        assertEquals(UsbLossSummary.Report(2, 48, 250, 100), losses.due(1_250, 48))
        assertNull(losses.due(60_000, 48))
    }

    @Test
    fun aLossToldElsewhereIsNotToldAgain() {
        losses.lost(1_000)
        assertNull("the count comes one check later", losses.due(1_250, 0))
        losses.told(48)
        losses.lost(5_000)
        assertNull(losses.due(5_250, 48))
        losses.lost(6_000)
        assertEquals(UsbLossSummary.Report(1, 12, 250, null), losses.due(6_250, 60))
    }
}
