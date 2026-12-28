package com.music.bitchord.playback.audio.bitperfect.usb

import org.junit.Assert.assertEquals
import org.junit.Test

class UsbSessionTallyTest {
    private val tally = UsbSessionTally()

    @Test
    fun withoutAStreamThereIsNothingToSay() = assertEquals("", tally.summary())

    @Test
    fun addsUpStreamsAndKeepsTheSlowestStart() {
        tally.started(1_040, 500)
        tally.started(300, 0)
        tally.streamClosed(streamedMs = 90_000, underruns = 0, lostFrames = 0, stalls = 0)
        tally.streamClosed(streamedMs = 60_000, underruns = 2, lostFrames = 12, stalls = 0)
        tally.streamClosed(streamedMs = 0, underruns = 0, lostFrames = 0, stalls = 1)
        assertEquals(
            "USB streams closed: 3, 2 with trouble, 2 min streamed, underruns=2 lost=12, " +
                "slowest start 1040 ms (lead-in silence 500 ms)",
            tally.summary(),
        )
    }
}
