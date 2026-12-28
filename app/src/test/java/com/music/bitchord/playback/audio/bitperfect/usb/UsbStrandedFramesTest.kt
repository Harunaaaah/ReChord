package com.music.bitchord.playback.audio.bitperfect.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbStrandedFramesTest {
    private val stranded = UsbStrandedFrames()

    @Test
    fun aRemainderIsSetAsideOnTheSecondIdenticalCheck() {
        assertFalse(stranded.check(1_000, 995, 0))
        assertEquals(0L, stranded.frames)
        assertTrue(stranded.check(1_000, 995, 0))
        assertEquals(5L, stranded.frames)
        assertFalse("only reported once", stranded.check(1_000, 995, 0))
    }

    @Test
    fun audioStillPendingIsNeverSetAside() {
        repeat(5) { assertFalse(stranded.check(1_000, 995, 5)) }
        // Pending again between two empty readings: the count starts over.
        assertFalse(stranded.check(1_000, 995, 0))
        assertFalse(stranded.check(1_000, 995, 1))
        assertFalse(stranded.check(1_000, 995, 0))
        assertEquals(0L, stranded.frames)
    }

    @Test
    fun progressOrANewWriteStartsTheCountAgain() {
        assertFalse(stranded.check(1_000, 990, 0))
        assertFalse(stranded.check(1_000, 995, 0))
        assertFalse(stranded.check(2_000, 995, 0))
        assertEquals(0L, stranded.frames)
    }

    @Test
    fun aSecondLossRaisesTheTotal() {
        repeat(2) { stranded.check(1_000, 995, 0) }
        assertFalse("later audio plays normally", stranded.check(2_000, 1_500, 495))
        assertEquals(5L, stranded.frames)
        assertFalse(stranded.check(2_000, 1_983, 0))
        assertTrue(stranded.check(2_000, 1_983, 0))
        assertEquals(17L, stranded.frames)
    }

    @Test
    fun aStreamThatNeverPlayedIsLeftToTheWatchdog() {
        repeat(5) { assertFalse(stranded.check(1_000, 0, 0)) }
        assertEquals(0L, stranded.frames)
    }

    @Test
    fun nothingIsSetAsideWithoutALoss() {
        repeat(5) { assertFalse(stranded.check(1_000, 1_000, 0)) }
        assertEquals(0L, stranded.frames)
    }

    @Test
    fun resetForgetsTheTotalAndTheCount() {
        repeat(2) { stranded.check(1_000, 995, 0) }
        stranded.reset()
        assertEquals(0L, stranded.frames)
        assertFalse(stranded.check(1_000, 995, 0))
    }
}
