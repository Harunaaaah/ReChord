/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.audio.bitperfect.usb

import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.VerificationTier
import dev.usbdac.AltFormat
import dev.usbdac.AltSetting
import dev.usbdac.BitPerfectBlocker
import dev.usbdac.BitPerfectState
import dev.usbdac.ClockChoice
import dev.usbdac.ClockResolution
import dev.usbdac.DacCapabilities
import dev.usbdac.DacStreamStats
import dev.usbdac.LinkSpeed
import dev.usbdac.Pacing
import dev.usbdac.RateRange
import dev.usbdac.StreamEncoding
import dev.usbdac.StreamState
import dev.usbdac.SyncType
import dev.usbdac.UacVersion
import dev.usbdac.VolumeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbdacTelemetryTest {

    private val defaultClock = ClockChoice(0, 41, emptyList(), ClockResolution.RESOLVED)

    private fun streamStats(
        bitPerfect: Boolean = true,
        blocker: BitPerfectBlocker? = null,
        underruns: Long = 0L,
        lostFrames: Long = 0L,
        feedbackLocked: Boolean = true,
        feedbackRateHz: Double? = 96_000.1,
    ) = DacStreamStats(
        state = StreamState.PLAYING,
        bitPerfect = bitPerfect,
        bitPerfectBlocker = blocker,
        softwareGain = 1f,
        underruns = underruns,
        lostFrames = lostFrames,
        shortPackets = 0L,
        zeroPackets = 0L,
        urbTimeouts = 0L,
        completedTransfers = 100L,
        framesWritten = 96_000L,
        framesCompleted = 96_000L,
        playedFrames = 96_000L,
        latencyFrames = 1024L,
        latencyMs = 10.0,
        queuedFrames = 2048L,
        bufferMs = 20L,
        bufferTargetMs = 20L,
        bufferCapacityMs = 250L,
        transferQueueDepth = 8,
        lastTurnaroundUs = 500L,
        maxTurnaroundUs = 1000L,
        lastSubmitGapUs = 500L,
        maxSubmitGapUs = 1000L,
        effectiveRateHz = 96_000.0,
        feedbackActive = true,
        feedbackReports = 100L,
        feedbackTimeouts = 0L,
        feedbackErrors = 0L,
        feedbackRejected = 0L,
        feedbackAgeMs = 4L,
        feedbackRateHz = feedbackRateHz,
        feedbackStale = false,
        feedbackLocked = feedbackLocked,
    )

    @Test
    fun mapsVerifiedPcmStreamWithClockAndFeedback() {
        val stats = streamStats(bitPerfect = true, feedbackLocked = true, feedbackRateHz = 96_000.1)
        val v = UsbdacTelemetry.buildVerification(
            bitPerfectState = BitPerfectState.Verified,
            uacVersion = UacVersion.V2,
            clock = defaultClock,
            pacing = Pacing.ExplicitFeedback(0x81),
            stats = stats,
            dsdMode = DsdTransportMode.NONE,
            dsdBitRate = null,
        )
        assertEquals(VerificationTier.VERIFIED, v.tier)
        assertNull(v.blockerCode)
        assertEquals("UAC 2.0", v.uacVersion)
        assertEquals("Clock #41", v.clockPath)
        assertEquals("Explicit (locked)", v.pacingMode)
        assertEquals("Clock #41 · Explicit (locked)", UsbdacTelemetry.clockAndPacingSummary(v))
    }

    @Test
    fun mapsNotVerifiedBlockerAndLostFrames() {
        val stats = streamStats(
            bitPerfect = false,
            blocker = BitPerfectBlocker.LOST_FRAMES,
            lostFrames = 7L,
            underruns = 2L,
            feedbackLocked = false,
        )
        val v = UsbdacTelemetry.buildVerification(
            bitPerfectState = BitPerfectState.NotVerified(BitPerfectBlocker.LOST_FRAMES, "lost"),
            uacVersion = UacVersion.V2,
            clock = defaultClock,
            pacing = Pacing.ImplicitFeedback(1, 1, 0x82),
            stats = stats,
            dsdMode = DsdTransportMode.NONE,
            dsdBitRate = null,
        )
        assertEquals(VerificationTier.DIRECT_UNVERIFIED, v.tier)
        assertEquals(UsbdacTelemetry.BLOCKER_LOST_FRAMES, v.blockerCode)
        assertEquals(7L, v.lostFrames)
        assertEquals(2L, v.underruns)
        assertEquals("Implicit (syncing)", v.pacingMode)
    }

    @Test
    fun mapsDopAndNativeDsdRatesAndSetupSummaries() {
        val dop = UsbdacTelemetry.buildVerification(
            bitPerfectState = BitPerfectState.Verified,
            uacVersion = UacVersion.V2,
            clock = defaultClock,
            pacing = Pacing.ExplicitFeedback(0x81),
            stats = null,
            dsdMode = DsdTransportMode.DOP,
            dsdBitRate = 2_822_400,
        )
        assertEquals(DsdTransportMode.DOP, dop.dsdMode)
        assertEquals(2_822_400, dop.dsdBitRate)
        assertEquals("DSD64", UsbdacTelemetry.dsdRateShortLabel(dop.dsdBitRate))
        assertEquals("DSD128", UsbdacTelemetry.dsdRateShortLabel(5_644_800))
        assertEquals("DSD256", UsbdacTelemetry.dsdRateShortLabel(11_289_600))
        assertEquals("DSD512", UsbdacTelemetry.dsdRateShortLabel(22_579_200))
        assertEquals(
            "uac2 dop 176400Hz 24/32b 2ch alt=1 ep=0x1",
            UsbdacTelemetry.setupSummary(
                uac = UacVersion.V2,
                encoding = StreamEncoding.DOP,
                sampleRate = 176_400,
                validBits = 24,
                subslotBytes = 4,
                channels = 2,
                altSetting = 1,
                endpointAddress = 0x01,
            ),
        )
    }

    @Test
    fun mapsAllBlockersAndUac1EndpointClock() {
        assertEquals(
            "Endpoint clock",
            UsbdacTelemetry.clockLabel(clock = null, uacVersion = UacVersion.V1),
        )
        assertEquals("Host-paced", UsbdacTelemetry.pacingLabel(Pacing.Unsynchronized, null))
        assertEquals("Adaptive", UsbdacTelemetry.pacingLabel(Pacing.Adaptive, null))
        assertEquals("Synchronous", UsbdacTelemetry.pacingLabel(Pacing.Synchronous, null))
        for (blocker in BitPerfectBlocker.entries) {
            assertEquals(blocker.name, UsbdacTelemetry.blockerCode(blocker))
        }
    }

    @Test
    fun countersShowTheBufferAlwaysAndTheRestOnlyWhenNotZero() {
        val clean = streamStats().copy(maxTurnaroundUs = 0L, maxSubmitGapUs = 0L, feedbackAgeMs = null, feedbackRateHz = null)
        assertEquals(
            "state=PLAYING under=0 lost=0 buf=20/20/250ms queued=2048 latencyMs=10 rate=96000.0 fbLocked=yes",
            UsbdacTelemetry.counters(clean),
        )
        val troubled = clean.copy(
            underruns = 2L,
            lostFrames = 12L,
            workerGapOver10ms = 3L,
            maxWorkerGapUs = 14_900L,
            callbackRetirementLossOver10ms = 1L,
            adaptiveQueueSlots = 8L,
            adaptiveQueueUs = 1_000L,
            feedbackAgeMs = 12L,
            feedbackRateHz = 96_000.14,
            effectiveRateHz = Double.NaN,
        )
        assertEquals(
            "state=PLAYING under=2 lost=12 buf=20/20/250ms queued=2048 latencyMs=10 rate=? fbLocked=yes " +
                "gaps10=3 maxGapMs=14 lateRetireLost=1 queue=8/1000us fbAgeMs=12 fbRate=96000.1",
            UsbdacTelemetry.counters(troubled),
        )
        val implicit = clean.copy(implicitInTransfers = 9L, implicitFifoDepth = 4, implicitFifoHighWater = 6, implicitWaits = 2L)
        assertTrue(UsbdacTelemetry.counters(implicit).endsWith(" ifbDepth=4/6 ifbWaits=2"))
    }

    @Test
    fun layoutListsEverySettingWithinItsLimit() {
        val pcm = AltSetting(
            interfaceNumber = 1,
            altSetting = 1,
            endpointAddress = 0x01,
            format = AltFormat.PCM,
            channels = 2,
            subslotBytes = 4,
            validBits = 24,
            rateRanges = emptyList(),
            sampleRates = listOf(44_100, 96_000),
            syncType = SyncType.ASYNCHRONOUS,
            feedbackEndpoint = 0x81,
            maxPacketBytes = 392,
            serviceIntervalUs = 125,
            uacVersion = UacVersion.V2,
        )
        val ranged = pcm.copy(altSetting = 2, sampleRates = emptyList(), rateRanges = listOf(RateRange(44_100, 48_000, 0)), feedbackEndpoint = null)
        fun dac(alts: List<AltSetting>) = DacCapabilities(
            uacVersion = UacVersion.V2,
            linkSpeed = LinkSpeed.HIGH,
            altSettings = alts,
            pcmSampleRates = listOf(44_100, 96_000),
            pcmBitDepths = listOf(24),
            channelCounts = listOf(2),
            supportsPcm = true,
            supportsDop = false,
            dopMaxDsdBitRate = null,
            supportsNativeDsd = false,
            nativeDsdBitRates = emptyList(),
            hasExplicitFeedback = true,
            volume = VolumeRange(-60.0, 0.0, 0.5),
            hasHardwareVolume = true,
            hasMute = true,
        )
        assertEquals(
            "uac=V2 link=HIGH volume=-60.0..0.0/0.5dB mute=yes dop=no dsd=no" +
                " | i1a1 PCM 24/32b 2ch 44.1/96 sync=ASYNC fb=0x81 max=392 int=125" +
                " | i1a2 PCM 24/32b 2ch 44.1-48 sync=ASYNC max=392 int=125",
            UsbdacTelemetry.layoutSummary(dac(listOf(pcm, ranged))),
        )
        assertEquals(1_000, UsbdacTelemetry.layoutSummary(dac(List(60) { pcm })).length)
    }

    @Test
    fun effectiveVerificationTierTreatsSoftwareGainOnlyAsVerifiedUnlessHostPacedOrLost() {
        val swOnly = UsbdacTelemetry.buildVerification(
            bitPerfectState = BitPerfectState.NotVerified(BitPerfectBlocker.SOFTWARE_GAIN, "gain"),
            uacVersion = UacVersion.V2,
            clock = defaultClock,
            pacing = Pacing.ExplicitFeedback(0x81),
            stats = streamStats(bitPerfect = false, blocker = BitPerfectBlocker.SOFTWARE_GAIN),
            dsdMode = DsdTransportMode.NONE,
            dsdBitRate = null,
        )
        assertEquals(VerificationTier.DIRECT_UNVERIFIED, swOnly.tier)
        assertEquals(UsbdacTelemetry.BLOCKER_SOFTWARE_GAIN, swOnly.blockerCode)
        assertEquals(VerificationTier.VERIFIED, UsbdacTelemetry.effectiveVerificationTier(swOnly))

        // The state still holds the reason from the start of the stream; the live one counts.
        for (stale in listOf(BitPerfectBlocker.NO_STREAM, BitPerfectBlocker.FEEDBACK_UNLOCKED, BitPerfectBlocker.PAYLOAD_UNVERIFIED)) {
            fun verification(live: BitPerfectBlocker) = UsbdacTelemetry.buildVerification(
                bitPerfectState = BitPerfectState.NotVerified(stale, "start"),
                uacVersion = UacVersion.V2,
                clock = defaultClock,
                pacing = Pacing.ExplicitFeedback(0x81),
                stats = streamStats(bitPerfect = false, blocker = live),
                dsdMode = DsdTransportMode.NONE,
                dsdBitRate = null,
            )
            val quiet = verification(BitPerfectBlocker.SOFTWARE_GAIN)
            assertEquals(VerificationTier.VERIFIED, UsbdacTelemetry.effectiveVerificationTier(quiet))
            val clock = verification(BitPerfectBlocker.CLOCK_UNVERIFIED)
            assertEquals(VerificationTier.DIRECT_UNVERIFIED, UsbdacTelemetry.effectiveVerificationTier(clock))
        }

        val hostPaced = UsbdacTelemetry.buildVerification(
            bitPerfectState = BitPerfectState.NotVerified(BitPerfectBlocker.SOFTWARE_GAIN, "gain"),
            uacVersion = UacVersion.V2,
            clock = defaultClock,
            pacing = Pacing.Unsynchronized,
            stats = streamStats(bitPerfect = false, blocker = BitPerfectBlocker.SOFTWARE_GAIN),
            dsdMode = DsdTransportMode.NONE,
            dsdBitRate = null,
        )
        assertEquals(VerificationTier.DIRECT_UNVERIFIED, UsbdacTelemetry.effectiveVerificationTier(hostPaced))

        val withLostFrames = swOnly.copy(lostFrames = 2L)
        assertEquals(VerificationTier.DIRECT_UNVERIFIED, UsbdacTelemetry.effectiveVerificationTier(withLostFrames))

        val clockUnverified = swOnly.copy(blockerCode = UsbdacTelemetry.BLOCKER_CLOCK_UNVERIFIED)
        assertEquals(VerificationTier.DIRECT_UNVERIFIED, UsbdacTelemetry.effectiveVerificationTier(clockUnverified))

        val rawDsdSwGain = swOnly.copy(dsdMode = DsdTransportMode.DOP)
        assertEquals(VerificationTier.DIRECT_UNVERIFIED, UsbdacTelemetry.effectiveVerificationTier(rawDsdSwGain))
    }
}
