package com.music.bitchord.playback.audio.bitperfect.route

import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.BitPerfectTransportException
import com.music.bitchord.playback.audio.bitperfect.FailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OutputSupervisorSettleTest {
    private var now = 1_000L
    private val memory = RouteMemory { now }
    private val supervisor = OutputSupervisor(memory)

    private val exact44 = RouteCandidate(
        driver = BitPerfectDriver.AAUDIO_EXCLUSIVE,
        attachment = "${RouteMemory.WIRED_ATTACHMENT}jack",
        sampleRate = 44_100,
        channels = 2,
        bits = 16,
        convert = false,
    )
    private val converted44 = RouteCandidate(
        driver = BitPerfectDriver.AAUDIO_EXCLUSIVE,
        attachment = "${RouteMemory.WIRED_ATTACHMENT}jack",
        sampleRate = 44_100,
        channels = 2,
        bits = 16,
        convert = true,
    )

    private fun plan(vararg candidates: RouteCandidate) = RoutePlan(
        mode = BitPerfectMode.USB_ANDROID,
        steps = candidates.map { RouteStep.Try(it) },
    )

    @Test
    fun wiredExclusiveUnavailableSettlesWhenConvertedFallbackOpens() {
        val opened = supervisor.open(plan(exact44, converted44)) { candidate ->
            if (candidate == exact44) {
                throw BitPerfectTransportException(BitPerfectOutput.EXCLUSIVE_UNAVAILABLE, kind = FailureKind.IO)
            }
            candidate
        }
        assertEquals(converted44, opened)
        assertNotNull(supervisor.settled)
        assertEquals(44_100, supervisor.settled?.rate)

        // Next 44.1 kHz track starts a new stream: exact44 stays settled/skipped instead of failing again.
        supervisor.newStream()
        assertEquals(SkipReason.FAILED, memory.blocked(exact44))
        assertNull(memory.blocked(converted44))
    }

    @Test
    fun wiredExclusiveUnavailableDoesNotSettleWithoutConvertedFallback() {
        val unconvertedFallback = RouteCandidate(
            driver = BitPerfectDriver.DIRECT_PCM,
            attachment = "${RouteMemory.WIRED_ATTACHMENT}jack",
            sampleRate = 44_100,
            channels = 2,
            bits = 16,
            convert = false,
        )
        val opened = supervisor.open(plan(exact44, unconvertedFallback)) { candidate ->
            if (candidate == exact44) {
                throw BitPerfectTransportException(BitPerfectOutput.EXCLUSIVE_UNAVAILABLE, kind = FailureKind.IO)
            }
            candidate
        }
        assertEquals(unconvertedFallback, opened)
        assertNull(supervisor.settled)
        supervisor.newStream()
        assertNull(memory.blocked(exact44))
    }

    @Test
    fun wiredExclusiveUnavailableSettleClearsOnJackReplug() {
        supervisor.open(plan(exact44, converted44)) { candidate ->
            if (candidate == exact44) {
                throw BitPerfectTransportException(BitPerfectOutput.EXCLUSIVE_UNAVAILABLE, kind = FailureKind.IO)
            }
            candidate
        }
        supervisor.newStream()
        assertEquals(SkipReason.FAILED, memory.blocked(exact44))

        memory.invalidate { it.attachment.startsWith(RouteMemory.WIRED_ATTACHMENT) }
        assertNull(memory.blocked(exact44))
    }
}
