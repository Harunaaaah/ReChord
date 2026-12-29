/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.playback.audio.bitperfect

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.os.Build
import android.os.Looper
import android.util.Log
import com.music.bitchord.BuildConfig
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.data.settings.BuiltInDacMode
import com.music.bitchord.data.settings.UsbBufferProfile
import com.music.bitchord.data.settings.UsbCompatibilityMode
import com.music.bitchord.data.settings.UsbDsdMode
import com.music.bitchord.playback.output.AudioRouting
import com.music.bitchord.playback.audio.bitperfect.route.AndroidUsbSnapshot
import com.music.bitchord.playback.audio.bitperfect.route.AndroidWarmup
import com.music.bitchord.playback.audio.bitperfect.route.DeviceProfiles
import com.music.bitchord.playback.audio.bitperfect.route.DeviceSnapshot
import com.music.bitchord.playback.audio.bitperfect.route.MixerAnswerRetry
import com.music.bitchord.playback.audio.bitperfect.route.MixerOnlyRates
import com.music.bitchord.playback.audio.bitperfect.route.OutputRoutePlanner
import com.music.bitchord.playback.audio.bitperfect.route.OutputSupervisor
import com.music.bitchord.playback.audio.bitperfect.route.RouteCandidate
import com.music.bitchord.playback.audio.bitperfect.route.RouteMemory
import com.music.bitchord.playback.audio.bitperfect.route.RoutePlan
import com.music.bitchord.playback.audio.bitperfect.route.RoutingInputs
import com.music.bitchord.playback.audio.bitperfect.route.SettingsSnapshot
import com.music.bitchord.playback.audio.bitperfect.route.SkipReason
import com.music.bitchord.playback.audio.bitperfect.route.StreamFormat
import com.music.bitchord.playback.audio.bitperfect.route.UsbArrival
import com.music.bitchord.playback.audio.bitperfect.route.UsbDirectSnapshot
import com.music.bitchord.playback.audio.bitperfect.route.WiredSnapshot
import com.music.bitchord.playback.audio.bitperfect.usb.DacReturnWindow
import com.music.bitchord.playback.audio.bitperfect.usb.HardwareVolume
import com.music.bitchord.playback.audio.bitperfect.usb.HardwareVolumeFacts
import com.music.bitchord.playback.audio.bitperfect.usb.ExactPcmSupport
import com.music.bitchord.playback.audio.bitperfect.usb.PersistedDsdCapabilities
import com.music.bitchord.playback.audio.bitperfect.usb.PersistedPcmCapabilities
import com.music.bitchord.playback.audio.bitperfect.usb.UsbDirectDevices
import com.music.bitchord.playback.audio.bitperfect.usb.UsbFailureClass
import com.music.bitchord.playback.audio.bitperfect.usb.UsbRetryPolicy
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacDirectTransport
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacNativeGuard
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacSessionHost
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacSessionOptions
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacSilentKeepAlive
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacTelemetry
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacWakeLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Why Bit-Perfect / Direct USB is currently paused or waiting rather than streaming exclusively. */
enum class DirectUsbBlockReason {
    DOLBY_ATMOS,
    PERMISSION_NEEDED,
    VOLUME_APPROVAL_NEEDED,
    USB_HOST_UNAVAILABLE,
    CAR_PROJECTION,
    NON_USB_OUTPUT,
    MULTICHANNEL,
    UNSUPPORTED_FORMAT,
    TEMPORARY_HOLD,
    WIRED_STANDARD_SELECTED,
    NATIVE_UNAVAILABLE,
}

/** What a [BitPerfectAudioSink] asks of [BitPerfectOutput], kept narrow so a test can stand in for it. */
internal interface BitPerfectOutputs {
    fun canOpen(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any): Boolean

    fun canOpenRawDsd(dsdBitRate: Int, channels: Int, requester: Any): Boolean = false

    fun open(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any): BitPerfectTransport

    fun openRawDsd(dsdBitRate: Int, channels: Int, requester: Any): BitPerfectTransport =
        throw BitPerfectTransportException("unsupported", kind = FailureKind.FORMAT_REJECTED)

    fun noteRawDsdFailed() = Unit

    fun release(requester: Any)

    fun publish(status: BitPerfectOutput.Status, requester: Any)

    fun publishIdle(requester: Any)

    fun isPolicyCurrent(transport: BitPerfectTransport): Boolean = true

    /** What changed under [transport], for the log; null while its policy still holds. */
    fun policyChange(transport: BitPerfectTransport): String? =
        if (isPolicyCurrent(transport)) null else "unknown"

    /** A new stream may try every candidate again. */
    fun newStream() = Unit

    /**
     * Records that [transport] failed. True when another candidate remains, so
     * the sink should release this one and [open] again.
     */
    fun recover(transport: BitPerfectTransport, reason: TransportFailure, requester: Any): Boolean = false

    fun reportAndroidMixerFallback(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) = Unit

    /** See [BitPerfectOutput.normalOutputPending]. */
    fun normalOutputPending(): Boolean

    /**
     * Whether the reopen after a failure must still wait. Direct USB tried again
     * on the same DAC waits only a short settle; anything else waits for
     * [normalOutputPending].
     */
    fun reopenPending(): Boolean = normalOutputPending()

    /** How long the sink may go on trying outputs after a fault before normal output plays instead. */
    fun failoverLimitMs(): Long = BitPerfectAudioSink.FAILOVER_LIMIT_MS

    /** The open output has played steadily, so its earlier faults no longer count. */
    fun onPlayedSteadily(transport: BitPerfectTransport) = Unit

    /** Called when [BitPerfectAudioSink] stops waiting to reopen at the failover time limit. */
    fun onFailoverTimeout(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) = Unit

    /** The volume the sink must apply to [transport]'s samples; null when it applies none. */
    fun softwareLevel(transport: BitPerfectTransport): Float? = null

    /** Linear gain the sink must apply to [transport]'s samples; null when it applies none. */
    fun softwareGain(transport: BitPerfectTransport): Double? =
        softwareLevel(transport)?.let(BitPerfectPcm::softwareGain)

    /** The share of the signal let through on [transport] while Android's volume cannot be lowered. */
    fun reductionGain(transport: BitPerfectTransport): Float = 1f

    /** The same for normal output. */
    fun normalReductionGain(): Float = 1f

    /** Silence to play on [transport] before the music; 0 when none is due. */
    fun leadInMs(transport: BitPerfectTransport): Int = 0

    /** The silence asked for on [transport] has been played through. */
    fun leadInPlayed(transport: BitPerfectTransport) = Unit

    /** Called once when [transport] confirms advancing audio on its verified route. */
    fun onTransportAdvancing(transport: BitPerfectTransport) = Unit

    /** The DAC may have switched away, so the next open is due its silence again. */
    fun forgetLeadIn() = Unit

    /** Normal output has let go of its Android track. */
    fun noteNormalOutputStopped() = Unit

    /**
     * Stops [requester]'s output but keeps the DAC claimed for its next open. True
     * when kept; otherwise the transport is still open, to be closed and released.
     * [resting] is for a pause, which has no end in sight, rather than a change of format.
     */
    fun park(requester: Any, resting: Boolean = false): Boolean = false

    /** Gives back whatever [requester] left parked. */
    fun discardParked(requester: Any) = Unit

    /** Another app holds the audio, so an idle DAC is given up quickly. */
    fun audioTakenByAnotherApp(): Boolean = false

    /** How long Direct USB may keep the DAC through a passing loss of audio; null to give it up as usual. */
    fun briefFocusHoldMs(): Long? = null

    /**
     * Whether playback stands still because someone wants it to: the listener paused,
     * the queue ended or another app has the audio. False while it only waits for data.
     */
    fun pausedByListener(): Boolean = true

    /** Whether the reopen now due claims Direct USB again, rather than another output. */
    fun retriesDirectUsb(): Boolean = false

    /** Lets the phone sleep again after a [BitPerfectTransport.closeForRetry] that led nowhere. */
    fun releaseGuards(generation: Long) = Unit

    /** Playback stood still for [waitedMs] with no audio data; [resumed] when the data came. */
    fun noteDataWait(waitedMs: Long, resumed: Boolean) = Unit

    /** Playing music stood still for [waitedMs] with no audio data, for the [count]th time. */
    fun noteShortDataWait(waitedMs: Long, count: Int) = Unit

    /** Counts the listener's play and pause presses; see [FocusHandoff]. */
    fun listenerActions(): Int = 0
}

/**
 * Process-wide owner of the one exclusive output. [OutputRoutePlanner] decides
 * which outputs a stream may use and an [OutputSupervisor] per sink walks them;
 * this object gathers the device facts for the first and opens what the second
 * picks.
 *
 * Both crossfade players build a [BitPerfectAudioSink], but a DAC opened
 * bit-perfect has room for a single stream: Android's bit-perfect mixer
 * mutes everything else, and a claimed USB interface belongs to one handle.
 * Whichever sink opens first holds it until it releases; the other is told
 * no and stays on the ordinary path.
 *
 * A candidate that failed is remembered in [RouteMemory], so a track that keeps
 * failing is not retried on every buffer.
 */
internal object BitPerfectOutput {

    internal const val TAG = "BitPerfectOutput"
    const val NO_ANDROID_MIXER_PROFILE = "no_android_mixer_profile"
    const val ANDROID_MIXER_FORMAT_MISMATCH = "android_mixer_format_mismatch"
    const val ANDROID_MIXER_REJECTED = "android_mixer_rejected"
    const val DIRECT_ROUTED_TO_MIXER = "direct_routed_to_mixer"
    internal const val MAX_RATE_ATTEMPTS = 3
    /** How long a stopped Direct USB stream may wait for the next one. */
    internal const val PARK_MS = 15_000L
    const val EXCLUSIVE_UNAVAILABLE = "exclusive_unavailable"
    internal const val WIRED_ATTACHMENT = RouteMemory.WIRED_ATTACHMENT
    internal const val ANDROID_USB_ATTACHMENT = RouteMemory.ANDROID_ATTACHMENT

    data class Status(
        val active: Boolean = false,
        val driver: String? = null,
        val deviceName: String? = null,
        val sampleRateHz: Int = 0,
        val outputBits: Int = 0,
        val channelCount: Int = 0,
        val validOutputBits: Int = 0,
        val dacOutputVerified: Boolean = false,
        val sourceBits: Int = 0,
        val sourceRateHz: Int = 0,
        /** False once any sample of the current track had to be rounded. */
        val exact: Boolean = true,
        /**
         * The DAC can't take this track as it is, so it is being converted to
         * the best format the DAC has. Never [exact]: check this one first.
         */
        val dacLimited: Boolean = false,
        /** Why the last attempt fell back to normal output, if it did. */
        val fallbackReason: String? = null,
        val openingUsb: Boolean = false,
        val androidMixerOutputVerified: Boolean = false,
        val exclusiveOutputVerified: Boolean = false,
        val generation: Long? = null,
        val selectedVolumeMode: UsbVolumeMode? = null,
        val appliedGain: Float = 1f,
        val verification: TransportVerification? = null,
        val streamElapsedMs: Long = 0L,
        val wireIsFloat: Boolean = false,
    )

    internal val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    internal val _ready = MutableStateFlow(false)

    /**
     * Whether the selected mode has its device attached, so lossless tracks
     * will be going to the exclusive output: a USB DAC for either USB mode,
     * wired headphones for the built-in DAC. What settings fade and what
     * stops asking for Dolby Atmos follow this, not the bare mode — with the
     * mode on and nothing plugged in, everything plays as normal and should
     * look it.
     */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    internal val _dacAttached = MutableStateFlow(false)

    /** Whether a USB DAC or a wired output that ReChord keeps settings for is plugged in. */
    val dacAttached: StateFlow<Boolean> = _dacAttached.asStateFlow()

    internal val _directUsbBlockReason = MutableStateFlow<DirectUsbBlockReason?>(null)

    /** Active reason Bit-Perfect / Direct USB is paused or waiting; null when OFF or actively streaming. */
    val directUsbBlockReason: StateFlow<DirectUsbBlockReason?> = _directUsbBlockReason.asStateFlow()

    /** Called when an active or parked Direct USB DAC physically detaches (Android sends no BECOMING_NOISY). */
    @Volatile var onDirectUsbDetached: (() -> Unit)? = null

    /**
     * Called outside [BitPerfectOutput]'s monitor when an explicit retry or a bounded
     * post-hold reclaim needs [OutputTriggers] to rebuild players onto Direct USB.
     */
    @Volatile var onRebuildRequested: (() -> Unit)? = null

    /** How the wait for a DAC that dropped off USB ended; see [DacReturnWindow]. */
    enum class DacReturnEnd {
        /** Direct USB has it again and plays on. */
        RETURNED,

        /** It stayed away: playback must pause. */
        EXPIRED,

        /** Something else decided meanwhile: a pause, another app, a picked output, Android's driver. */
        CANCELLED,
    }

    /** Called outside this object's monitor when a wait for a dropped DAC is over. */
    @Volatile var onDacReturnEnded: ((DacReturnEnd) -> Unit)? = null

    /** True while Android's UsbManager still lists an attached USB audio device. */
    fun isUsbAttached(context: Context): Boolean =
        UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null

    /** Only looks: safe to call from a screen, before playback has started anything. */
    fun refreshDacAttached(context: Context) {
        val app = context.applicationContext
        val audio = app.getSystemService(AudioManager::class.java)
        _dacAttached.value = UsbDirectDevices.manager(app)?.let(UsbDirectDevices::audioDevice) != null ||
            audio?.let(MixerTransport::usbDevice) != null ||
            audio?.let(ExclusiveTransport::wiredHiResDevice) != null
        synchronized(this) {
            appContextForApprovals = app
            recomputeBlockReasonLocked()
        }
    }

    /** Detaches and closes any parked USB DAC claim (used when entering Android Auto, Cast, or Wear OS). */
    fun releaseParked(why: String) {
        val held = synchronized(this) { detachParkedLocked(why) }
        closeParkedAsync(held)
    }

    /** Fed by the session player; read by the sinks. Releases parked USB claims immediately on focus loss. */
    val focus = FocusHandoff(
        onTaken = {
            val held = synchronized(this) { detachParkedLocked("another app has the audio") }
            closeParkedAsync(held)
        },
        // The pause for a DAC that stayed away is over; this play is judged afresh.
        onListenerPlay = { forgetExpiredDacReturn() },
    )

    internal var watching = false

    /** Starts following the attached devices; [refreshReady] covers the mode and USB. */
    internal var lastOutputMode: BitPerfectMode? = null
    internal var lastAndroidUsbId: Int? = null
    @Volatile internal var effectiveMode: BitPerfectMode = BitPerfectMode.OFF

    internal const val CAPABILITY_PREFS = "rechord_dac_capabilities"
    internal const val WIRED_CAP_PREFIX = "wired_v2_"
    internal const val LEGACY_WIRED_CAP_PREFIX = "wired_"
    internal const val MEMORY_PREFS = "rechord_dac_memory"
    internal const val LEGACY_VOLUME_PREFIX = "usb_sw_vol_"
    internal const val USB_DSD_CAP_PREFIX = "usb_dsd_"
    internal const val USB_PCM_CAP_PREFIX = "usb_pcm_"
    internal val probeExecutor = Executors.newSingleThreadExecutor { Thread(it, "ReChord-DAC-probe") }

    internal data class WiredCapabilities(
        val key: String,
        val aaudioExclusiveSupported: Boolean,
        val directRatesByDepth: Map<Int, Set<Int>>,
    )

    @Volatile internal var wiredCapabilities: WiredCapabilities? = null
    @Volatile internal var probingWiredKey: String? = null
    internal var wiredProbeGeneration: Long = 0L
    @Volatile internal var capabilityResetGen: Long = 0L

    /** Clears wired route-memory entries so a mode change re-evaluates without wiping probed capabilities. */
    @Synchronized
    fun invalidateWiredRouteMemory() {
        routeMemory.invalidate { it.attachment.startsWith(WIRED_ATTACHMENT) }
        wiredMixerOnly.clear()
        routeExhausted = false
    }

    /** Clears cached wired capabilities and wired route-memory entries so a reset re-probes cleanly. */
    internal val _usbHasHardwareVolume = MutableStateFlow(false)
    val usbHasHardwareVolume: StateFlow<Boolean> = _usbHasHardwareVolume.asStateFlow()

    @Volatile internal var appContextForApprovals: Context? = null
    @Volatile internal var attached = false

    /**
     * Re-derived whenever any of its inputs moves — the mode, the attached
     * device, or the output opening and closing — rather than only on device
     * events. Computed once at the moment the mode went off, it caught the
     * stream that was still closing and stayed true with the mode off.
     */
    internal var lastPlannedChannels: Int? = null
    internal var lastDirectPlanSkips: List<SkipReason> = emptyList()
    internal var lastPlannedMode: BitPerfectMode? = null
    internal var lastPlannedAndroidUsbId: Int? = null

    internal var routeExhausted = false

    /** Per-sink reopen/warmup timers so a spare crossfade sink cannot clobber the active sink. */
    internal class ReopenState(usbMixerOnly: MixerOnlyRates, wiredMixerOnly: MixerOnlyRates) {
        @Volatile var directRetryAtMs = 0L
        @Volatile var policyReopenDirect = false
        @Volatile var androidPollAtMs = 0L
        @Volatile var androidWaitStartedAtMs: Long? = null
        val mixerAnswer = MixerAnswerRetry(usbMixerOnly, android.os.SystemClock::elapsedRealtime)
        val wiredMixerAnswer = MixerAnswerRetry(wiredMixerOnly, android.os.SystemClock::elapsedRealtime)
        @Volatile var failedDirectDepth: Int? = null
        /** The DAC's volume control went missing once in this stream and was given another chance. */
        @Volatile var volumeRetried = false
        @Volatile var seenDetachGen = 0L

        fun syncDetach(gen: Long) {
            if (seenDetachGen != gen) {
                seenDetachGen = gen
                androidPollAtMs = 0L
                androidWaitStartedAtMs = null
                mixerAnswer.reset()
                wiredMixerAnswer.reset()
                failedDirectDepth = null
            }
        }

        fun reset(gen: Long) {
            seenDetachGen = gen
            policyReopenDirect = false
            androidPollAtMs = 0L
            androidWaitStartedAtMs = null
            mixerAnswer.reset()
            wiredMixerAnswer.reset()
            failedDirectDepth = null
            volumeRetried = false
        }
    }

    @Volatile internal var detachGeneration = 0L

    /** Fixed-volume approval belongs to a DAC, never to a global setting. */
    data class FixedVolumeDevice(
        val key: String,
        val label: String,
        val approved: Boolean,
        /** Whether it is known if the DAC has a volume control of its own; false until it first opens. */
        val volumeKnown: Boolean,
    )
    internal const val FIXED_VOLUME_PREFS = "rechord_usb_fixed_volume_approvals"
    internal val _fixedVolumeDevice = MutableStateFlow<FixedVolumeDevice?>(null)
    val fixedVolumeDevice: StateFlow<FixedVolumeDevice?> = _fixedVolumeDevice.asStateFlow()
    internal val _fixedVolumeApprovalRequest = MutableStateFlow<FixedVolumeDevice?>(null)
    val fixedVolumeApprovalRequest: StateFlow<FixedVolumeDevice?> = _fixedVolumeApprovalRequest.asStateFlow()
    internal var declinedDuringAttachment: String? = null

    internal fun deviceKey(device: UsbDevice): String {
        // A serial distinguishes two identical models when Android exposes it.
        // Otherwise permission is remembered per USB model, not transient deviceId.
        val serial = runCatching { device.serialNumber }.getOrNull().orEmpty()
        return "${device.vendorId}:${device.productId}:${device.manufacturerName.orEmpty()}:" +
            "${device.productName.orEmpty()}:$serial"
    }

    internal val _hardwareVolume = MutableStateFlow<HardwareVolumeSnapshot?>(null)
    val hardwareVolume: StateFlow<HardwareVolumeSnapshot?> = _hardwareVolume.asStateFlow()
    internal data class PendingVolume(val transport: UsbdacDirectTransport, val db: Double)
    internal val pendingVolume = AtomicReference<PendingVolume?>(null)
    internal data class PendingMute(val transport: UsbdacDirectTransport, val muted: Boolean)
    internal val pendingMute = AtomicReference<PendingMute?>(null)
    internal val volumeExecutor = Executors.newSingleThreadExecutor { Thread(it, "BitChord-USB-volume") }

    /** Called by [UsbdacDirectTransport] when a hardware knob/button changes DAC volume. */
    internal fun onDirectUsbVolumeChanged(transport: UsbdacDirectTransport, snapshot: HardwareVolumeSnapshot?) {
        synchronized(this) {
            // While the DAC rests the keys are the phone's; its level is read again when it plays.
            if (volumeDac !== transport) return
            synchronized(DacVolume) {
                if (pendingVolume.get() != null || pendingMute.get() != null) {
                    _hardwareVolume.value = snapshot
                } else {
                    publishVolume(snapshot)
                }
            }
        }
    }

    internal var lastDetachNotifiedDeviceId: Int? = null
    /** Per-attachment Standard-mode transfer/clock failure count before auto-escalating to Extended. */
    internal val standardFailureCountsByDeviceId = ConcurrentHashMap<Int, Int>()
    /** Attached USB device IDs temporarily promoted to Extended mode after repeated Standard-mode failures. */
    internal val autoExtendedDeviceIds = ConcurrentHashMap.newKeySet<Int>()

    /** Called by [UsbdacDirectTransport] on [DacEvent.DeviceLost]: the DAC is gone, or resetting itself. */
    internal fun onDirectUsbDeviceLost(deviceId: Int) {
        val pause = synchronized(this) { departLocked(deviceId) }
        if (pause) onDirectUsbDetached?.invoke()
    }

    /**
     * Android can tell of a lost output before the stream or USB does: a held DAC that is no
     * longer listed is gone. Without this the pause for the lost output comes before the wait.
     */
    fun noteHeldDacGone(context: Context) {
        val held = synchronized(this) { directClaimLocked() } ?: return
        // No answer is not an unplug.
        val listed = runCatching { UsbDirectDevices.manager(context)?.deviceList?.values }.getOrNull() ?: return
        if (listed.none { it.deviceId == held.deviceId }) onDirectUsbDeviceLost(held.deviceId)
    }

    /** The DAC a Direct USB open is claiming, which nothing else shows until it has succeeded. */
    internal class DirectClaim(val deviceId: Int, val usbIds: String)
    internal var openingDirect: DirectClaim? = null

    /** The DAC Direct USB holds or is claiming. */
    internal fun directClaimLocked(): DirectClaim? =
        ((active as? UsbdacDirectTransport) ?: parked)?.let { DirectClaim(it.usbDeviceId, it.usbIds) } ?: openingDirect

    /** Guarded by this object's monitor, except for a glance at [DacReturnWindow.open]. */
    internal val dacReturn = DacReturnWindow { android.os.SystemClock.elapsedRealtime() }

    /** The sink whose DAC is waited for; no other may take the DAC first. */
    internal var dacReturnFor: Any? = null
    internal var dacReturnLookedAtMs = 0L
    internal val dacReturnTimer by lazy {
        Executors.newSingleThreadScheduledExecutor { Thread(it, "ReChord-DAC-return").apply { isDaemon = true } }
    }

    /**
     * Whether playback stands still for a DAC that dropped off USB. Device changes meanwhile are
     * part of that and must neither pause playback nor replace the players.
     */
    val awaitingDacReturn: Boolean
        get() = dacReturn.open && synchronized(this) {
            pollDacReturnLocked()
            dacReturn.open
        }

    /** A wait ended without the DAC, and playback has not been paused for it yet. */
    internal var dacReturnPauseOwed = false

    /** Whether playback must pause now because a DAC stayed away. True once for each such wait. */
    @Synchronized
    fun takeDacReturnPause(): Boolean {
        pollDacReturnLocked(now = true)
        return dacReturnPauseOwed.also { dacReturnPauseOwed = false }
    }

    internal fun dacReturnWaiting(): Boolean = dacReturn.open && synchronized(this) {
        pollDacReturnLocked()
        dacReturn.state == DacReturnWindow.State.WAITING
    }

    /** Whether [deviceId] is a connection the DAC has since replaced: late news of it means nothing. */
    internal fun isEarlierConnectionLocked(deviceId: Int): Boolean {
        val current = directClaimLocked()?.deviceId ?: dacReturn.deviceId.takeIf { dacReturn.open }
        return current != null && current != deviceId
    }

    /** Whether playback must pause because the DAC [deviceId] is gone, rather than wait for it. */
    internal fun departLocked(deviceId: Int): Boolean {
        if (isEarlierConnectionLocked(deviceId)) return false
        val held = directClaimLocked()
        if (beginDacReturnLocked(deviceId)) return false
        val statusDirect = _status.value.active && _status.value.driver == BitPerfectDriver.USB_DIRECT.label
        if ((held == null && !statusDirect) || lastDetachNotifiedDeviceId == deviceId) return false
        lastDetachNotifiedDeviceId = deviceId
        // Unplugged during a pause is what a listener does; under playing music it is worth a line.
        if (focus.stopped) {
            com.music.bitchord.data.AppDiagnostics.recordPlayback("USB DAC gone during a pause")
        } else {
            com.music.bitchord.data.AppDiagnostics.recordUsb("USB DAC gone: playback paused")
        }
        return true
    }

    /** Waits for the DAC [deviceId] to come back, if it was playing and still should be. */
    internal fun beginDacReturnLocked(deviceId: Int): Boolean {
        if (dacReturn.isFor(deviceId)) {
            dacReturn.begin(deviceId, "")
            return true
        }
        val held = directClaimLocked()?.takeIf { it.deviceId == deviceId } ?: return false
        if (lastDetachNotifiedDeviceId == deviceId || focus.stopped || focus.taken) return false
        if (effectiveConfiguredMode() != BitPerfectMode.USB_DIRECT) return false
        dacReturnFor = owner ?: openingRequester ?: parkedStream?.requester
        dacReturn.begin(deviceId, held.usbIds)
        dacReturnLookedAtMs = 0L
        com.music.bitchord.data.AppDiagnostics.recordUsb(
            "USB DAC ${held.usbIds} gone while playing: waiting for it to return, ${departureSurroundings()}",
        )
        // The stream looks by itself while it plays; these make sure the wait ends without it too.
        for (delay in listOf(DacReturnWindow.WINDOW_MS, DacReturnWindow.WINDOW_MS + DacReturnWindow.SETTLE_MS, DacReturnWindow.LIMIT_MS)) {
            dacReturnTimer.schedule(
                { synchronized(this) { pollDacReturnLocked(now = true) } }, delay + 20L, TimeUnit.MILLISECONDS,
            )
        }
        return true
    }

    /** A DAC Android still lists lost its stream, not its cable; a flat or charging phone hints at power. */
    internal fun departureSurroundings(): String = runCatching {
        val context = appContextForApprovals ?: return@runCatching "surroundings unknown"
        val listed = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null
        "still listed=${if (listed) "yes" else "no"}, ${com.music.bitchord.playback.diagnostics.PhoneFacts.powerState(context)}"
    }.getOrDefault("surroundings unknown")

    internal fun pollDacReturnLocked(now: Boolean = false) {
        if (!dacReturn.open) return
        val picked = AudioRouting.selectedKind
        // What the listener or another app decides counts at once.
        if (focus.stopped || focus.taken || AudioRouting.remoteSpeakerActive ||
            (picked != null && picked != AudioRouting.Kind.USB)
        ) {
            endDacReturnLocked(DacReturnEnd.CANCELLED)
            return
        }
        val modeChanged = effectiveConfiguredMode() != BitPerfectMode.USB_DIRECT
        val atMs = android.os.SystemClock.elapsedRealtime()
        if (!now && !modeChanged && atMs - dacReturnLookedAtMs < AndroidWarmup.POLL_MS) return
        dacReturnLookedAtMs = atMs
        val context = appContextForApprovals ?: return
        val manager = UsbDirectDevices.manager(context)
        val device = manager?.let(UsbDirectDevices::audioDevice)
        if (modeChanged) {
            // The new mode plays on through an attached DAC. Without one it must not start on the phone speaker.
            endDacReturnLocked(if (device != null) DacReturnEnd.CANCELLED else DacReturnEnd.EXPIRED)
            return
        }
        val state = dacReturn.look(device?.let(::usbIdsOf), device != null && manager.hasPermission(device))
        if (state == DacReturnWindow.State.EXPIRED || dacReturn.waitedMs >= DacReturnWindow.LIMIT_MS) {
            endDacReturnLocked(DacReturnEnd.EXPIRED)
        }
    }

    internal fun usbIdsOf(device: UsbDevice) =
        "${UsbdacTelemetry.hex4(device.vendorId)}:${UsbdacTelemetry.hex4(device.productId)}"

    internal fun endDacReturnLocked(end: DacReturnEnd) {
        val waited = dacReturn.waitedMs
        if (end == DacReturnEnd.EXPIRED) {
            lastDetachNotifiedDeviceId = dacReturn.deviceId
            dacReturnPauseOwed = true
            dacReturn.expire()
        } else {
            dacReturn.close()
        }
        dacReturnFor = null
        com.music.bitchord.data.AppDiagnostics.recordUsb(
            when (end) {
                DacReturnEnd.RETURNED -> "USB DAC returned: playing again after $waited ms"
                DacReturnEnd.EXPIRED -> "USB DAC did not return within $waited ms: playback paused"
                DacReturnEnd.CANCELLED -> "stopped waiting for the USB DAC after $waited ms"
            },
        )
        dacReturnTimer.execute { onDacReturnEnded?.invoke(end) }
    }

    /** The listener pressed play after that pause, or a new track starts. */
    @Synchronized
    internal fun forgetExpiredDacReturn() {
        if (dacReturn.state == DacReturnWindow.State.EXPIRED) dacReturn.close()
    }

    /** The stream has run out of time to play again: playback pauses, as for a DAC that stays away. */
    @Synchronized
    internal fun giveUpDacReturn() {
        if (dacReturn.open) endDacReturnLocked(DacReturnEnd.EXPIRED)
    }

    /** What an open is told while the DAC is away: the stream waits, silent, and asks again. */
    internal fun awaitingDac(cause: Throwable? = null) = BitPerfectTransportException(
        "usb_detached", cause, FailureKind.ROUTE_CHANGED, awaitsHandback = true, retrySame = true,
    )

    /**
     * Records a mid-stream Standard-mode clock/feedback/transfer fault so DACs that pass open()
     * and then fail mid-stream (e.g. explicit feedback outside the plausible rate window)
     * automatically escalate to Extended compatibility using the same per-attachment counter.
     */
    internal fun onDirectUsbStandardStreamFailure(deviceId: Int, usbIds: String, reason: String) {
        val context = appContextForApprovals ?: return
        val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
            ?.takeIf { it.deviceId == deviceId } ?: return
        recordStandardModeProtocolFailure(context, device, usbIds, reason)
    }

    internal fun recordStandardModeProtocolFailure(
        context: Context,
        device: UsbDevice,
        usbIds: String,
        reason: String,
    ): Boolean {
        val id = usbDacId(device)
        if (dacMemory(context).hasSavedCompatibilityMode(id)) return false
        val failures = standardFailureCountsByDeviceId.merge(device.deviceId, 1, Int::plus) ?: 1
        if (failures >= 2 && autoExtendedDeviceIds.add(device.deviceId)) {
            synchronized(this) {
                cachedUsbOptions = resolveUsbOptions(context, device)
            }
            com.music.bitchord.data.AppDiagnostics.recordUsb(
                "USB auto-escalated to Extended compatibility after $failures Standard failures: usb=$usbIds reason=$reason",
            )
            return true
        }
        return false
    }

    init {
        com.music.bitchord.data.AppDiagnostics.setLiveFeedbackTraceProvider(::captureLiveFeedbackTrace)
        com.music.bitchord.data.AppDiagnostics.setLiveUsbStateProvider {
            ((active as? UsbdacDirectTransport) ?: parked)?.describeForReport()
        }
        // A detached DAC stops its stream at once rather than at the next write.
        UsbDirectDevices.onDetached = detached@{ deviceId ->
            UsbdacSessionHost.onDetached(deviceId)
            val replaced = synchronized(this) { isEarlierConnectionLocked(deviceId) }
            if (replaced) {
                // Late news of a DAC that is already back: what plays now is not touched.
                return@detached
            }
            UsbdacSilentKeepAlive.onDetached()
            standardFailureCountsByDeviceId.remove(deviceId)
            autoExtendedDeviceIds.remove(deviceId)
            rawDsdSuppressedUntilMs = 0L
            var detachedParked: Parked? = null
            var notifyDetachPause = false
            synchronized(this) {
                // Before the stream is marked, so its fault already finds the wait open.
                notifyDetachPause = departLocked(deviceId)
                val activeDirect = (active as? UsbdacDirectTransport)?.takeIf { it.usbDeviceId == deviceId }
                activeDirect?.let {
                    it.markDetached()
                    publishVolume(null)
                    DacVolume.onSoftwareLevel(null)
                }
                val parkedDirect = parked?.takeIf { it.usbDeviceId == deviceId }
                routeMemory.invalidateUsb()
                // A DAC that is really gone has nothing to wait for.
                handback.clear()
                usbArrival.onDetached(deviceId)
                detachGeneration++
                leadHeard = null
                clearPlannedSkipsLocked()
                if (autoReclaimedHoldDeviceId == deviceId) autoReclaimedHoldDeviceId = null
                parkedDirect?.let {
                    it.markDetached()
                    detachedParked = detachParkedLocked("unplugged") { cur -> cur.transport === it }
                }
                cachedUsbOptions = appContextForApprovals?.let { resolveUsbOptions(it) } ?: UsbdacSessionOptions()
                recomputeBlockReasonLocked()
            }
            closeParkedAsync(detachedParked)
            if (notifyDetachPause) onDirectUsbDetached?.invoke()
        }
    }

    /**
     * Serializes blocking transport open/retune I/O on ExoPlayer's audio thread.
     * Lock order: openLock -> BitPerfectOutput (this) -> OutputSupervisor -> RouteMemory -> memoryLock / DacVolume.
     * Main-thread methods must never acquire openLock.
     */
    internal val openLock = Any()
    internal var owner: Any? = null
    internal var openingRequester: Any? = null
    internal var openCancelledByRelease = false
    @Volatile internal var active: BitPerfectTransport? = null
    internal var activeAdvancingGeneration: Long = -1L

    internal val handback = UsbHandback { android.os.SystemClock.elapsedRealtime() }.apply {
        onLimit = { waitedMs ->
            com.music.bitchord.data.AppDiagnostics.recordUsb(
                "handback limit reached after $waitedMs ms: Android never listed the DAC's output again",
            )
        }
    }

    val hasActiveDirectUsb: Boolean get() = active is UsbdacDirectTransport || parked != null

    internal val _holdsDirectUsb = MutableStateFlow(false)

    /** [hasActiveDirectUsb] to follow: as long as it is true the app must not be frozen, or no other app gets the DAC. */
    val holdsDirectUsb: StateFlow<Boolean> = _holdsDirectUsb.asStateFlow()

    /** After every change of [active] or [parkedStream] that lasts. */
    internal fun noteHeldLocked() {
        _holdsDirectUsb.value = hasActiveDirectUsb
        if (parkedStream?.resting != true) holdWatch.stop()
    }

    /** ReChord was swiped away: from here on a pause gives the DAC back instead of holding it. */
    @Volatile internal var appClosed = false

    fun onAppClosed() {
        appClosed = true
        releaseParked("ReChord was closed")
    }

    fun onAppOpened() {
        appClosed = false
    }

    /** Another app must still get a DAC that is held through a pause. */
    internal val holdWatch = DacHoldWatch(
        follow = { onChange ->
            val audio = appContextForApprovals?.getSystemService(AudioManager::class.java)
            val callback = object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<android.media.AudioPlaybackConfiguration>?) = onChange()
            }
            audio?.registerAudioPlaybackCallback(callback, android.os.Handler(android.os.Looper.getMainLooper()));
            { audio?.unregisterAudioPlaybackCallback(callback) }
        },
        later = { delayMs, task ->
            val future = parkTimer.schedule(task, delayMs, TimeUnit.MILLISECONDS);
            { future.cancel(false) }
        },
        taken = { focus.taken || appContextForApprovals?.let(::isAnotherAppPlayingMedia) == true },
        release = { releaseParked("another app has the audio") },
    )

    /** The mode the current devices and picks resolve to. */
    val currentMode: BitPerfectMode get() = effectiveMode

    /** Whether the current devices and picks still call for Direct USB. */
    val targetsDirectUsb: Boolean get() = effectiveMode == BitPerfectMode.USB_DIRECT

    /** The DAC Direct USB holds, which Android does not list meanwhile. */
    val heldUsbName: String? get() = ((active as? UsbdacDirectTransport) ?: parked)?.deviceName

    val directHandbackRecent: Boolean get() = handback.recent

    /**
     * Whether a track meant for Android's side of the DAC should wait: the
     * direct driver has just let go of it, and Android's own USB audio driver
     * has not re-attached yet. Until it does the DAC is not an audio output at
     * all, and a track started now would play from the phone's speaker — a local
     * Dolby or multichannel file following a lossless one, say. See [UsbHandback].
     * An exclusive Android track that is slow to let go is waited for the same way.
     */
    fun normalOutputPending(context: Context): Boolean = handback.pending {
        context.getSystemService(AudioManager::class.java)?.let(MixerTransport::usbDevice) != null
    } || AudioTrackTransportSession.releasePending

    internal val routeMemory = RouteMemory(
        clock = { android.os.SystemClock.elapsedRealtime() },
        onLasting = { candidate, reason -> saveLastingFailure(candidate, reason) },
    )
    internal var routedSettings: SettingsSnapshot? = null
    internal var routedWiredId: Int? = null
    internal var lastUsbSettings: RouteMemory.UsbSettings? = null
    @Volatile internal var activeUsbPolicy: ActiveUsbPolicy? = null
    @Volatile internal var cachedUsbOptions = UsbdacSessionOptions()
    internal data class ActiveUsbPolicy(
        val revision: Long,
        val softwareVolume: Boolean,
        val convert: Boolean,
        val options: UsbdacSessionOptions,
    )

    internal val systemOutputHold = SystemOutputHold { android.os.SystemClock.elapsedRealtime() }
    internal var holdExpiryTask: ScheduledFuture<*>? = null
    internal var autoReclaimedHoldDeviceId: Int? = null

    /** Set while a failing output is passed over: no sink takes an exclusive one, until it lapses. */
    var systemOutputOnly: Boolean
        get() = systemOutputHold.active
        set(value) {
            if (!value) {
                systemOutputHold.clear()
                synchronized(this) {
                    holdExpiryTask?.cancel(false)
                    holdExpiryTask = null
                    lastDirectPlanSkips = emptyList()
                    recomputeBlockReasonLocked()
                }
            } else {
                if (systemOutputHold.engage()) {
                    com.music.bitchord.data.AppDiagnostics.recordUsb(
                        "exclusive outputs passed over for Android's own choice after repeated output errors; " +
                            "retried after ${SystemOutputHold.HOLD_MS / 1000} s",
                    )
                }
                synchronized(this) {
                    holdExpiryTask?.cancel(false)
                    holdExpiryTask = parkTimer.schedule(
                        {
                            val shouldAutoReclaim = synchronized(this) {
                                lastDirectPlanSkips = emptyList()
                                recomputeBlockReasonLocked()
                                val ctx = appContextForApprovals
                                val audio = ctx?.getSystemService(AudioManager::class.java)
                                val mgr = ctx?.let(UsbDirectDevices::manager)
                                val dev = mgr?.let(UsbDirectDevices::audioDevice)
                                val canReclaim = dev != null &&
                                    mgr.hasPermission(dev) &&
                                    effectiveConfiguredMode() == BitPerfectMode.USB_DIRECT &&
                                    targetsDirectUsb &&
                                    !hasActiveDirectUsb &&
                                    !_status.value.active &&
                                    audio?.isMusicActive == true &&
                                    autoReclaimedHoldDeviceId != dev.deviceId
                                if (canReclaim) {
                                    autoReclaimedHoldDeviceId = dev.deviceId
                                    routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
                                }
                                canReclaim
                            }
                            if (shouldAutoReclaim) onRebuildRequested?.invoke()
                        },
                        SystemOutputHold.HOLD_MS + 50L,
                        TimeUnit.MILLISECONDS,
                    )
                    recomputeBlockReasonLocked()
                }
            }
        }

    @Volatile internal var rawDsdSuppressedUntilMs = 0L
    internal const val RAW_DSD_SUPPRESS_MS = 15_000L

    fun noteRawDsdFailed() {
        rawDsdSuppressedUntilMs = android.os.SystemClock.elapsedRealtime() + RAW_DSD_SUPPRESS_MS
    }

    fun canStreamRawDsd(dsdBitRate: Int, channels: Int): Boolean {
        val context = appContextForApprovals ?: return false
        probeColdStartDsdCapabilitiesIfNeeded(context, dsdBitRate, channels)
        return canOpenRawDsd(context, dsdBitRate, channels, requester = null)
    }

    /**
     * Whether the currently connected USB DAC advertises PCM carrier capacity for DoP at
     * [dsdBitRate] and [channels] while Auto mode did not already select Native DSD or
     * explicit DoP (used to surface a volume-safety DoP prompt for DoP-only DACs).
     */
    fun connectedUsbSupportsDop(context: Context, dsdBitRate: Int, channels: Int = 2): Boolean {
        if (dsdBitRate <= 0 || channels !in 1..2) return false
        val manager = UsbDirectDevices.manager(context) ?: return false
        val device = UsbDirectDevices.audioDevice(manager) ?: return false
        val autoMode = resolveDsdModeForDevice(context, device, dsdBitRate, channels, UsbDsdMode.AUTO)
        if (autoMode != DsdTransportMode.NONE) return false
        return resolveDsdModeForDevice(context, device, dsdBitRate, channels, UsbDsdMode.DOP) ==
            DsdTransportMode.DOP
    }

    /**
     * Whether the DAC would get DSD at [dsdBitRate] as it is in the [chosen] mode, were it not for
     * the app's own volume, which raw DSD cannot carry.
     */
    fun softwareVolumeBlocksRawDsd(
        context: Context,
        dsdBitRate: Int,
        channels: Int,
        chosen: UsbDsdMode,
    ): Boolean {
        if (dsdBitRate <= 0 || channels !in 1..2 || chosen == UsbDsdMode.PCM) return false
        val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return false
        val blocked = wantsSoftwareVolume(context, device) &&
            !mayUseHardwareVolume(context, device) &&
            !isFixedVolumeApproved(context, device)
        return blocked &&
            resolveDsdModeForDevice(context, device, dsdBitRate, channels, chosen) != DsdTransportMode.NONE
    }

    @Synchronized
    internal fun allowsRawDsdForOwnership(requester: Any?): Boolean =
        requester == null ||
            ((owner == null || owner === requester) && (openingRequester == null || openingRequester === requester))

    @Synchronized
    internal fun canOpenRawDsd(context: Context, dsdBitRate: Int, channels: Int, requester: Any?): Boolean {
        if (!UsbdacNativeGuard.available || dsdBitRate <= 0 || channels !in 1..2) return false
        if (systemOutputOnly) return false
        if (android.os.SystemClock.elapsedRealtime() < rawDsdSuppressedUntilMs) return false
        // Crossfade bails while bit-perfect is ready/active (CrossfadeController), so an
        // extractor probe (`requester == null`) is allowed while the current sink owns the
        // DAC — keeping gapless DSD album transitions and PCM -> DSD transitions in raw DSD.
        if (!allowsRawDsdForOwnership(requester)) return false
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        val mode = resolveEffectiveMode(context, audio)
        if (mode != BitPerfectMode.USB_DIRECT) return false
        val manager = UsbDirectDevices.manager(context) ?: return false
        val device = UsbDirectDevices.audioDevice(manager) ?: return false
        if (!manager.hasPermission(device)) return false
        val options = resolveUsbOptions(context, device)
        if (options.dsdMode == UsbDsdMode.PCM) return false
        val resolved = resolveDsdModeForDevice(context, device, dsdBitRate, channels, options.dsdMode)
        if (resolved == DsdTransportMode.NONE) return false
        val volMode = OutputRoutePlanner.volumeMode(
            hardwareAvailable = mayUseHardwareVolume(context, device),
            softwareEnabled = false,
            fixedApproved = isFixedVolumeApproved(context, device),
        )
        return volMode != null
    }

    /** Whether a sink asking for this stream now could get the exclusive output. */
    @Synchronized
    fun canOpen(context: Context, sampleRate: Int, channels: Int, sourceBits: Int, requester: Any): Boolean {
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        val held = systemOutputOnly
        val format = StreamFormat(sampleRate, channels, sourceBits)
        if (held) recordNormalWithDac(context, audio, "system output only", null, format)
        // Another player holding or opening the output is a crossfade or pre-buffer probe, not a fault.
        if (held || (owner != null && owner !== requester) ||
            (openingRequester != null && openingRequester !== requester)
        ) return false
        if (effectiveConfiguredMode() == BitPerfectMode.OFF) {
            effectiveMode = BitPerfectMode.OFF
            return false
        }
        if (dacReturn.open) {
            if (dacReturnFor != null && dacReturnFor !== requester) return false
            if (dacReturnWaiting()) return channels in 1..2
        }
        val plan = plan(context, routingInputs(context, audio, format))
        offerBlockedApproval(context, plan)
        offerBlockedPermission(context, plan)
        if (plan.candidates.isNotEmpty()) return true
        // The DAC's Android outputs are only missing for a moment: [open] waits for them. The same
        // just after a release or a plug, when an empty plan is not yet an answer (see [AndroidWarmup]).
        val waits = channels in 1..2 &&
            (((plan.mode == BitPerfectMode.USB_DIRECT || plan.mode == BitPerfectMode.USB_ANDROID) &&
                normalOutputPending(context)) || androidWarming(context, plan))
        // Mode OFF (a picked speaker, Bluetooth, HDMI) and more than two channels are choices, not faults.
        if (!waits && plan.mode != BitPerfectMode.OFF && channels in 1..2) {
            recordNormalWithDac(context, audio, "no output of the plan can open", plan, format)
        }
        return waits
    }

    /** What Android answered for the Android USB steps, for the log; see [OutputDiagnostics.androidSkipDetail]. */
    internal fun androidSkipDetail(audio: AudioManager, format: StreamFormat): String {
        val device = MixerTransport.usbDevice(audio)
        val mixerStatus = device?.let { MixerTransport.mixerStatus(audio, it) } ?: "no usb output"
        val mixerHasFormat = if (device != null && Build.VERSION.SDK_INT >= 34) {
            MixerTransport.bitPerfectProfiles(audio, device)?.any {
                it.format.sampleRate == format.sampleRate &&
                    MixerTransport.bits(it.format.encoding) >= format.sourceBits
            }
        } else {
            null
        }
        val probe = if (Build.VERSION.SDK_INT >= 29) {
            val allowFloat = DeviceProfiles.forUsbOutput(
                device?.productName?.toString().orEmpty(),
            ).allowFloatDirectPcm
            DirectAudioTrackTransport.candidateDepths(allowFloat = allowFloat).associateWith {
                DirectAudioTrackTransport.supports(format.sampleRate, format.channels, it, allowFloat = allowFloat)
            }
        } else {
            emptyMap()
        }
        val allOutputs = AudioRouting.outputDevices(audio)
        val route = allOutputs
            .let { AudioRouting.activeOf(it, null) }
            ?.let { AudioRouting.kindOf(it, allOutputs)?.name } ?: "none"
        return OutputDiagnostics.androidSkipDetail(mixerStatus, mixerHasFormat, probe, route)
    }

    /** One line when a stream goes to normal output while a USB DAC is attached; see [OutputDiagnostics]. */
    internal fun recordNormalWithDac(
        context: Context,
        audio: AudioManager,
        reason: String,
        plan: RoutePlan?,
        format: StreamFormat,
    ) {
        runCatching {
            val manager = UsbDirectDevices.manager(context)
            val direct = manager?.let(UsbDirectDevices::audioDevice)
            val listed = MixerTransport.usbDevice(audio) != null
            if (direct == null && !listed) return
            OutputDiagnostics.recordOnce(
                OutputDiagnostics.normalWithDacLine(
                    reason = reason,
                    configured = effectiveConfiguredMode().name,
                    effective = (plan?.mode ?: effectiveMode).name,
                    picked = AudioRouting.selectedKind?.name ?: "none",
                    newest = AudioRouting.newestKind?.name ?: "none",
                    sdk = Build.VERSION.SDK_INT,
                    androidListed = listed,
                    directPermission = direct?.let { manager.hasPermission(it) },
                    ladder = plan?.let(OutputDiagnostics::ladder).orEmpty(),
                    android = androidSkipDetail(audio, format),
                ),
            )
        }
    }

    internal data class OpenPrep(
        val inputs: RoutingInputs,
        val plan: RoutePlan,
        val warming: Boolean,
        val usbRevision: Long,
        val softwareVolume: Boolean,
        val detachGen: Long,
    )

    /** Opens the first output of the plan that will, for [requester], or throws with the reason. */
    internal fun open(
        context: Context,
        supervisor: OutputSupervisor,
        reopen: ReopenState,
        format: StreamFormat,
        requester: Any,
    ): BitPerfectTransport {
        val audio = context.getSystemService(AudioManager::class.java)
            ?: throw BitPerfectTransportException("no_audio_manager")
        val prep = synchronized(this) {
            if ((owner != null && owner !== requester) ||
                (openingRequester != null && openingRequester !== requester)
            ) {
                throw BitPerfectTransportException("busy")
            }
            if (dacReturn.open) {
                if (dacReturnFor != null && dacReturnFor !== requester) throw BitPerfectTransportException("busy")
                if (dacReturnWaiting()) throw awaitingDac()
            }
            if (dacReturn.state == DacReturnWindow.State.EXPIRED) {
                // The stream that waited ends here, and playback pauses.
                dacReturn.close()
                throw BitPerfectTransportException("no_usb", kind = FailureKind.ROUTE_CHANGED)
            }
            val detachGen = detachGeneration
            reopen.syncDetach(detachGen)
            val inputs = routingInputs(context, audio, format)
            val plan = plan(context, inputs)
            offerBlockedApproval(context, plan)
            offerBlockedPermission(context, plan)
            val warming = androidWarming(context, plan, format)
            if (format.dsdBitRate == null) noteWarmupEnd(context, audio, reopen, plan, warming)
            if (plan.ignoredTransient) {
                OutputDiagnostics.recordOnce(
                    "retrying outputs held back after an earlier fault: ${OutputDiagnostics.ladder(plan).joinToString(",")}",
                )
            }
            val prepared = OpenPrep(
                inputs = inputs,
                plan = plan,
                warming = warming,
                usbRevision = routeMemory.usbRevision,
                softwareVolume = AppSettings.usbSoftwareVolume.value,
                detachGen = detachGen,
            )
            // Claim the open slot last so an exception during prep can never strand openingRequester.
            openingRequester = requester
            openCancelledByRelease = false
            prepared
        }
        var chosen: RouteCandidate? = null
        var directDacId: DacId? = null
        val transport: BitPerfectTransport
        val androidUsb: Boolean
        try {
            synchronized(openLock) {
                val opened = try {
                    supervisor.open(prep.plan) { candidate ->
                        directDacId = null
                        try {
                            openCandidate(
                                context, audio, prep.inputs, reopen, candidate, supervisor.retrying,
                            ) { directDacId = it }.also { chosen = candidate }
                        } catch (error: BitPerfectTransportException) {
                            val (logRate, logBits) = openFailureDimensions(candidate, format)
                            OutputDiagnostics.recordOpenFailure(
                                OutputDiagnostics.openFailureLine(
                                    candidate.driver, logRate, logBits, candidate.convert, error,
                                ),
                                error,
                                candidate.driver,
                            )
                            val mayRepeat = MixerAnswerRetry.mayRepeat(
                                candidate.driver,
                                wired = candidate.attachment.startsWith(WIRED_ATTACHMENT),
                                code = error.message,
                                awaitsHandback = error.awaitsHandback,
                                usbAttached = usbAttachedNow(context),
                            )
                            val mixerRetryMs = if (mayRepeat) {
                                mixerAnswerDelay(audio, reopen, candidate)
                            } else {
                                null
                            }
                            if (mixerRetryMs != null) {
                                reopen.androidPollAtMs = android.os.SystemClock.elapsedRealtime() + mixerRetryMs
                                throw BitPerfectTransportException(
                                    error.message.orEmpty(), error, error.kind, awaitsHandback = true, retrySame = true,
                                )
                            }
                            if (!error.awaitsHandback &&
                                (prep.plan.mode == BitPerfectMode.USB_DIRECT || prep.plan.mode == BitPerfectMode.USB_ANDROID) &&
                                error.kind == FailureKind.ROUTE_CHANGED &&
                                usbAttachedNow(context)
                            ) {
                                reopen.androidPollAtMs = android.os.SystemClock.elapsedRealtime() + AndroidWarmup.POLL_MS
                                throw BitPerfectTransportException(
                                    error.message.orEmpty(), error, error.kind, awaitsHandback = true, retrySame = true,
                                )
                            }
                            throw error
                        }
                    }
                } catch (error: BitPerfectTransportException) {
                    // The DAC dropped while it was being claimed.
                    if (dacReturnWaiting()) throw awaitingDac(error)
                    if (supervisor.retrying) {
                        val now = android.os.SystemClock.elapsedRealtime()
                        reopen.directRetryAtMs = maxOf(reopen.directRetryAtMs, now + supervisor.retryDelayMs)
                        com.music.bitchord.data.AppDiagnostics.recordUsb(
                            "Direct USB open to be retried: class=${error.usbFailure?.name ?: "RETUNE"}, " +
                                "retry=${supervisor.retriesUsed}, waitMs=${reopen.directRetryAtMs - now}",
                        )
                    }
                    // Only a claim still waiting for the previous release keeps the short settle.
                    if (!(error.awaitsHandback && error.message == UsbdacDirectTransport.CLOSING_MESSAGE)) {
                        reopen.policyReopenDirect = false
                    }
                    val rawDsd = format.dsdBitRate != null
                    if (!rawDsd && !error.awaitsHandback && prep.warming) {
                        // Android may not offer the DAC's outputs yet: ask again shortly, until the window ends.
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (reopen.androidWaitStartedAtMs == null) reopen.androidWaitStartedAtMs = now
                        reopen.androidPollAtMs = now + AndroidWarmup.POLL_MS
                        throw BitPerfectTransportException(
                            error.message.orEmpty(), error, error.kind, awaitsHandback = true,
                        )
                    }
                    if (!rawDsd && !error.awaitsHandback &&
                        (prep.plan.mode == BitPerfectMode.USB_DIRECT || prep.plan.mode == BitPerfectMode.USB_ANDROID) &&
                        normalOutputPending(context)
                    ) {
                        throw BitPerfectTransportException(
                            error.message.orEmpty(), error, error.kind, awaitsHandback = true,
                        )
                    }
                    throw error
                }
                reopen.policyReopenDirect = false
                noteMixerAnswerOpened(reopen, opened, chosen)
                supervisor.settled?.let { note ->
                    com.music.bitchord.data.AppDiagnostics.recordUsb(
                        "internal DAC: ${note.rate} Hz plays as ${opened.driver.name} ${opened.sampleRate}Hz/" +
                            "${opened.outputBits}bit; ${note.refused} refused outputs skipped for " +
                            "${note.skipMs / 60_000} minutes",
                    )
                }
                androidUsb = opened !is UsbdacDirectTransport &&
                    opened.driver != BitPerfectDriver.ANDROID_MIXER &&
                    chosen?.attachment?.startsWith(WIRED_ATTACHMENT) == false
                val direct = opened as? UsbdacDirectTransport
                val abortReason = synchronized(this) {
                    val detachedDuringOpen = direct != null && detachGeneration != prep.detachGen &&
                        !isUsbDeviceListed(context, direct.usbDeviceId)
                    val wasCancelled = (openingRequester === requester && openCancelledByRelease) ||
                        (owner != null && owner !== requester)
                    when {
                        detachedDuringOpen -> "usb_detached"
                        wasCancelled -> "released"
                        else -> {
                            openingRequester = null
                            openCancelledByRelease = false
                            if (androidUsb) {
                                // Only when handing back from Direct USB: soften Android's visible
                                // slider once (lower-only) before Direct PCM audio begins.
                                applyDirectHandbackCapIfDue(context)
                            }
                            owner = requester
                            leadTarget = chosen?.attachment
                                ?.takeIf { !it.startsWith(WIRED_ATTACHMENT) }
                                ?.let { dacId(context, audio, it) }
                                ?.let { opened to it }
                            if (direct != null) {
                                directHandbackCap.clear()
                                androidMixerSessionLevel = null
                                _usbHasHardwareVolume.value = direct.volume != null
                                directDacId?.let { id ->
                                    val kind = directKind(direct)
                                    volumeTarget = VolumeTarget(direct, id, kind)
                                    useVolumeMemory(id, kind)
                                }
                            }
                            activeUsbPolicy = direct?.let {
                                val resolvedOptions = resolveUsbOptions(context)
                                cachedUsbOptions = resolvedOptions
                                ActiveUsbPolicy(
                                    prep.usbRevision,
                                    prep.softwareVolume,
                                    prep.inputs.settings.convert,
                                    resolvedOptions,
                                )
                            }
                            active = opened
                            noteHeldLocked()
                            if (direct != null) {
                                lastDetachNotifiedDeviceId = null
                            }
                            if (dacReturn.open) {
                                endDacReturnLocked(if (direct != null) DacReturnEnd.RETURNED else DacReturnEnd.CANCELLED)
                            }
                            if (direct == null) {
                                val id = chosen?.let { dacId(context, audio, it.attachment) }
                                // Android passes a bit-perfect mixer's samples past its media volume,
                                // so the sink seeds directly from Android's live STREAM_MUSIC level
                                // (lower-capped once when handing back from Direct USB) and dB curve.
                                if (opened.driver == BitPerfectDriver.ANDROID_MIXER) {
                                    val level = initialAndroidMixerLevelLocked(context, audio)
                                    val dbSteps = mixerVolumeDbSteps(audio)
                                    sinkVolume = SinkVolume.of(opened, level, dbSteps)
                                    volumeTarget = id?.let { VolumeTarget(opened, it, VolumeKind.ANDROID_MEDIA) }
                                    id?.let { useVolumeMemory(it, VolumeKind.ANDROID_MEDIA) }
                                }
                            }
                            publishVolume(direct?.volume)
                            DacVolume.onSoftwareLevel(
                                if (direct == null) sinkVolume?.level else direct.takeIf { it.softwareVolume }?.softwareLevel,
                            )
                            null
                        }
                    }
                }
                if (abortReason != null) {
                    if (abortReason == "usb_detached") direct?.markDetached()
                    runCatching { opened.close() }.onFailure { Log.w(TAG, "Could not close aborted transport", it) }
                    if (direct != null) {
                        synchronized(this) {
                            if (active !is UsbdacDirectTransport && parked == null) letGoOfUsb()
                            noteHeldLocked()
                        }
                    }
                    if (abortReason == "usb_detached" && dacReturnWaiting()) throw awaitingDac()
                    throw BitPerfectTransportException(abortReason, kind = FailureKind.ROUTE_CHANGED)
                }
                transport = opened
            }
        } finally {
            synchronized(this) {
                openingDirect = null
                if (openingRequester === requester) {
                    openingRequester = null
                    openCancelledByRelease = false
                }
            }
        }
        // Why a preferred output was passed over is for the logs, not the screen.
        supervisor.note?.let {
            Log.i(TAG, "Using ${transport.driver.label} for $format; passed over $it")
            OutputDiagnostics.recordPassedOver(transport.driver, it, transport.sampleRate, transport.validBits) {
                // Android's side of a USB DAC: what it offered, when the mixer was passed over or Direct PCM plays.
                if (it.driver == BitPerfectDriver.ANDROID_MIXER ||
                    (transport.driver == BitPerfectDriver.DIRECT_PCM && androidUsb)
                ) {
                    androidUsbDetail(context, audio, format, transport)
                } else {
                    ""
                }
            }
        }
        OutputDiagnostics.noteOpened(
            transport.driver,
            OutputDiagnostics.openSummary(
                driver = transport.driver,
                usbIds = (transport as? UsbdacDirectTransport)?.usbIds,
                sourceRate = format.sampleRate,
                sourceBits = format.sourceBits,
                outRate = transport.sampleRate,
                container = transport.outputBits,
                validBits = transport.validBits,
                converted = chosen?.convert == true,
                volume = transport.selectedVolumeMode,
            ),
        )
        return transport
    }

    @Synchronized
    internal fun recover(
        supervisor: OutputSupervisor,
        reopen: ReopenState,
        transport: BitPerfectTransport,
        reason: TransportFailure,
        requester: Any,
    ): Boolean {
        if (owner !== requester || active !== transport) return false
        if (reason.policy) {
            // Not a fault: nothing is blocked, counted or waited on beyond the DAC's own settle.
            if (transport.isRawDsd && !rawDsdStillAllowedForPolicy(transport)) {
                return false
            }
            val direct = effectiveMode == BitPerfectMode.USB_DIRECT
            // The settle time is in place before the flag that waits on it.
            if (direct) reopen.directRetryAtMs = android.os.SystemClock.elapsedRealtime() + UsbHandback.FAILED_CLAIM_SETTLE_MS
            reopen.policyReopenDirect = direct
            return true
        }
        val usbAttached = usbDirectAttached()
        val playedAudio = activeAdvancingGeneration == transport.generation
        val dacOutput = transport is UsbdacDirectTransport || leadTarget?.first === transport
        val directLost = transport is UsbdacDirectTransport && reason.disconnected
        val mayRetry = if (directLost) {
            // The stream can notice before the news of the unplug arrives.
            beginDacReturnLocked((transport as UsbdacDirectTransport).usbDeviceId)
        } else {
            // Without the DAC (or after a 0-frame disconnect death), do not retry: pause cleanly.
            dacOutput && usbAttached && (!reason.disconnected || playedAudio)
        }
        val attached = appContextForApprovals?.let(UsbDirectDevices::manager)?.let(UsbDirectDevices::audioDevice)
        val usbFailure = reason.usbFailure?.let { failure ->
            val context = appContextForApprovals
            if (context != null && attached != null) answerMissingVolume(context, attached, reopen, failure) else failure
        }
        val more = supervisor.recordFailure(
            kind = reason.kind,
            mayRetry = mayRetry,
            disconnected = reason.disconnected,
            usbFailure = usbFailure,
        )
        if (directLost && !more && dacReturn.open) endDacReturnLocked(DacReturnEnd.EXPIRED)
        if (transport is UsbdacDirectTransport && !reason.disconnected) {
            reopen.failedDirectDepth = transport.negotiatedRequestBits
            clearPreferredDepthOnFailureLocked(transport)
        }
        if (reason.kind == FailureKind.ROUTE_CHANGED && (more || !reason.disconnected)) {
            // A DAC that is re-enumerating comes back as an Android output shortly.
            // Only for the DAC's own outputs: a wired jack's route loss has no wait.
            if (usbAttached && leadTarget?.first === transport) {
                val now = android.os.SystemClock.elapsedRealtime()
                handback.start(UsbHandback.FAILED_CLAIM_SETTLE_MS)
                reopen.androidPollAtMs = now + AndroidWarmup.POLL_MS
                if (transport is UsbdacDirectTransport) {
                    reopen.directRetryAtMs = now + UsbHandback.FAILED_CLAIM_SETTLE_MS
                }
            }
        }
        com.music.bitchord.data.AppDiagnostics.recordUsb(
            "output failed while playing: ${transport.driver.name} kind=${reason.kind.name}, " +
                "code=${OutputDiagnostics.sanitize(reason.message, 64)}, " +
                "class=${usbFailure?.name ?: "none"}, " +
                "retry=${if (supervisor.retrying) "${supervisor.retriesUsed} in ${supervisor.retryDelayMs} ms" else "no"}, " +
                "more=${if (more) "yes" else "no"}",
        )
        if (supervisor.retrying) {
            // The claim is given up and taken again after a short settle.
            reopen.directRetryAtMs = android.os.SystemClock.elapsedRealtime() + supervisor.retryDelayMs
        }
        return more
    }

    /** When a USB DAC was last seen newly attached (not at the first look); see [AndroidWarmup]. */
    internal val usbArrival = UsbArrival()

    /** As [UsbArrival.mixerOnly], for the internal DAC. */
    internal val wiredMixerOnly =
        MixerOnlyRates(RouteMemory.STALL_RETRY_MS) { android.os.SystemClock.elapsedRealtime() }

    /** Time since the DAC was released by Direct USB or attached, whichever is the more recent. */
    internal fun androidWarmupSince(): Long? {
        val now = android.os.SystemClock.elapsedRealtime()
        return AndroidWarmup.sinceChange(handback.sinceReleaseMs, usbArrival.seenAtMs?.let { now - it })
    }

    /** When normal output last let go of its Android track. */
    @Volatile internal var normalStoppedAtMs: Long? = null

    /**
     * As [androidWarmupSince], and also after our own Android tracks: any of them can still hold
     * the DAC when the next one asks for it. Only for Android's mixer answers, never for the wait
     * on a DAC that offers nothing at all.
     */
    internal fun mixerAnswerSince(): Long? {
        val now = android.os.SystemClock.elapsedRealtime()
        return listOfNotNull(
            androidWarmupSince(),
            AudioTrackTransportSession.sinceReleaseMs,
            normalStoppedAtMs?.let { now - it },
        ).minOrNull()
    }

    /** How long to wait before Direct PCM is asked again; null to take Android's mixer as its answer. */
    internal fun mixerAnswerDelay(audio: AudioManager, reopen: ReopenState, candidate: RouteCandidate): Long? {
        val wired = candidate.attachment.startsWith(WIRED_ATTACHMENT)
        val retry = if (wired) reopen.wiredMixerAnswer else reopen.mixerAnswer
        val delay = if (wired) {
            // The rates listed for a phone's own output are its mixer's, not those Direct PCM opens
            // at. Before anything of ours played, something else may still hold the output.
            retry.next(
                candidate.sampleRate, mixerAnswerSince() ?: 0L, rateListed = true,
                hasAlternative = routeMemory.wasSettled(candidate),
            )
        } else {
            // An empty list means Android lists no limit.
            val rates = MixerTransport.usbDevice(audio)?.sampleRates ?: intArrayOf()
            retry.next(
                candidate.sampleRate, mixerAnswerSince(), rateListed = rates.isEmpty() || candidate.sampleRate in rates,
            )
        }
        if (delay == null && retry.exhausted) {
            com.music.bitchord.data.AppDiagnostics.recordUsb(
                "Direct PCM ${candidate.sampleRate} Hz${if (wired) " (internal DAC)" else ""}: Android kept answering " +
                    "with its mixer after ${retry.attempts} repeats; not waited for again " +
                    if (wired) "for ${RouteMemory.STALL_RETRY_MS / 60_000} minutes" else "on this connection",
            )
        }
        return delay
    }

    internal fun noteMixerAnswerOpened(reopen: ReopenState, opened: BitPerfectTransport, chosen: RouteCandidate?) {
        val wired = chosen?.attachment?.startsWith(WIRED_ATTACHMENT) == true
        val retry = if (wired) reopen.wiredMixerAnswer else reopen.mixerAnswer
        val repeats = retry.attempts
        if (opened.driver == BitPerfectDriver.DIRECT_PCM && chosen != null && retry.opened(chosen.sampleRate)) {
            com.music.bitchord.data.AppDiagnostics.recordPlayback(
                "Direct PCM ${chosen.sampleRate} Hz${if (wired) " (internal DAC)" else ""} " +
                    "opened exactly after $repeats repeats",
            )
        }
        reopen.mixerAnswer.reset()
        reopen.wiredMixerAnswer.reset()
    }

    internal fun usbAttachedNow(context: Context) =
        UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null

    internal fun isUsbDeviceListed(context: Context, deviceId: Int): Boolean = runCatching {
        UsbDirectDevices.manager(context)?.deviceList?.values?.any { it.deviceId == deviceId }
    }.getOrNull() == true

    internal fun attachedUsbDeviceId(context: Context): Int? =
        UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)?.deviceId

    /** True when Android routes media to the listed USB DAC but exposes zero bit-perfect mixer and Direct PCM profiles. */
    internal fun androidUsbLacksExclusiveOutput(audio: AudioManager?): Boolean {
        if (audio == null || Build.VERSION.SDK_INT < 29 || hasActiveDirectUsb) return false
        val usbAudio = MixerTransport.usbDevice(audio) ?: return false
        if (!mediaTargetsUsb(audio)) return false
        val hasMixer = Build.VERSION.SDK_INT >= 34 &&
            !MixerTransport.bitPerfectProfiles(audio, usbAudio).isNullOrEmpty()
        if (hasMixer) return false
        val allowFloat = DeviceProfiles.forUsbOutput(
            usbAudio.productName?.toString().orEmpty(),
        ).allowFloatDirectPcm
        val hasDirect = DirectAudioTrackTransport.candidateDepths(allowFloat = allowFloat).any { depth ->
            DirectAudioTrackTransport.supports(48_000, 2, depth, allowFloat = allowFloat) ||
                DirectAudioTrackTransport.supports(44_100, 2, depth, allowFloat = allowFloat)
        }
        return !hasDirect
    }

    internal fun recordAndroidSupportFact(context: Context, audio: AudioManager?, plan: RoutePlan) {
        val deviceId = attachedUsbDeviceId(context) ?: return
        val hasAndroidExclusive = plan.candidates.any {
            it.driver == BitPerfectDriver.ANDROID_MIXER || it.driver == BitPerfectDriver.DIRECT_PCM
        }
        if (hasAndroidExclusive) {
            usbArrival.clearAndroidUnsupported(deviceId)
        } else if (plan.candidates.isEmpty() &&
            (plan.mode == BitPerfectMode.USB_ANDROID || plan.mode == BitPerfectMode.USB_DIRECT) &&
            androidUsbLacksExclusiveOutput(audio)
        ) {
            usbArrival.markAndroidUnsupported(deviceId)
        }
    }

    internal fun openFailureDimensions(candidate: RouteCandidate, format: StreamFormat): Pair<Int, Int> =
        if (candidate.driver == BitPerfectDriver.DIRECT_PCM) {
            candidate.sampleRate to candidate.bits
        } else {
            format.sampleRate to format.sourceBits
        }

    internal fun rawDsdAllowedAfterPolicyChange(
        effectiveMode: BitPerfectMode,
        dsdMode: UsbDsdMode,
        knownCapabilities: Boolean,
        resolvedMode: DsdTransportMode,
    ): Boolean {
        if (effectiveMode != BitPerfectMode.USB_DIRECT || dsdMode == UsbDsdMode.PCM) return false
        if (!knownCapabilities) return true
        return resolvedMode != DsdTransportMode.NONE
    }

    /** Returns `(knownCapabilities, resolvedDsdMode)` for [device] under [options]. */
    internal fun resolveDsdStateForDevice(
        context: Context,
        device: UsbDevice,
        dsdBitRate: Int,
        channels: Int,
        options: UsbdacSessionOptions,
    ): Pair<Boolean, DsdTransportMode> {
        val live = UsbdacSessionHost.cachedCapabilities(device.deviceId)
        if (live != null) {
            return true to UsbdacSessionHost.resolveDsdMode(live, dsdBitRate, channels, options.dsdMode)
        }
        val persisted = DacCapabilityStore.capabilityPrefs(context)
            .getString("$USB_DSD_CAP_PREFIX${deviceKey(device)}", null)
            ?.let(PersistedDsdCapabilities::decode)
            ?.takeIf { it.compatibilityMode == options.compatibilityMode }
        if (persisted != null) {
            return true to UsbdacSessionHost.resolveDsdMode(persisted, dsdBitRate, channels, options.dsdMode)
        }
        return false to DsdTransportMode.NONE
    }

    /** Whether an active raw-DSD stream can still reopen as raw DSD under the updated policy. */
    internal fun rawDsdStillAllowedForPolicy(transport: BitPerfectTransport): Boolean {
        val ctx = appContextForApprovals ?: return false
        val device = UsbDirectDevices.manager(ctx)?.let(UsbDirectDevices::audioDevice) ?: return false
        val options = resolveUsbOptions(ctx, device)
        val bitRate = transport.verification?.dsdBitRate ?: (transport.sampleRate * 8)
        val (known, resolved) = resolveDsdStateForDevice(ctx, device, bitRate, transport.channelCount, options)
        return rawDsdAllowedAfterPolicyChange(effectiveMode, options.dsdMode, known, resolved)
    }

    /** Whether [plan] is empty only because Android may not offer the DAC's outputs yet. */
    internal fun androidWarming(context: Context, plan: RoutePlan, format: StreamFormat? = null): Boolean {
        if (format?.dsdBitRate != null) return false
        val deviceId = attachedUsbDeviceId(context)
        return AndroidWarmup.waits(
            mode = plan.mode,
            usbAttached = deviceId != null,
            planHasOutput = plan.candidates.isNotEmpty(),
            sinceChangeMs = androidWarmupSince(),
            knownUnsupported = usbArrival.isAndroidUnsupported(deviceId),
        )
    }

    /** One line when a wait for Android's outputs was long or in vain. */
    internal fun noteWarmupEnd(
        context: Context,
        audio: AudioManager,
        reopen: ReopenState,
        plan: RoutePlan,
        warming: Boolean,
    ) {
        val began = reopen.androidWaitStartedAtMs ?: return
        if (warming && plan.candidates.isEmpty()) return
        reopen.androidWaitStartedAtMs = null
        recordAndroidSupportFact(context, audio, plan)
        val waited = android.os.SystemClock.elapsedRealtime() - began
        if (plan.candidates.isNotEmpty() && !OutputDiagnostics.shouldReportSlowStart(waited)) return
        com.music.bitchord.data.AppDiagnostics.run {
            if (plan.candidates.isNotEmpty()) {
                recordPlayback("Android offered the DAC's outputs after waiting $waited ms")
            } else {
                recordUsb("Android offered no output for the DAC after waiting $waited ms")
            }
        }
    }

    /** Flush warmup expiry diagnostics when the sink's failover cap cuts off the wait before another [open]. */
    @Synchronized
    internal fun onFailoverTimeout(context: Context, reopen: ReopenState, format: StreamFormat) {
        val began = reopen.androidWaitStartedAtMs ?: return
        reopen.androidWaitStartedAtMs = null
        reopen.androidPollAtMs = 0L
        val waited = android.os.SystemClock.elapsedRealtime() - began
        com.music.bitchord.data.AppDiagnostics.recordUsb(
            "Android offered no output for the DAC after waiting $waited ms",
        )
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val plan = plan(context, routingInputs(context, audio, format))
        // Only record unsupported after Android had sufficient warmup time to advertise profiles.
        if (waited >= MIN_UNSUPPORTED_WARMUP_MS || androidWarmupSince()?.let { it >= AndroidWarmup.WINDOW_MS } == true) {
            recordAndroidSupportFact(context, audio, plan)
        }
        if (plan.candidates.isEmpty() && plan.mode != BitPerfectMode.OFF) {
            recordNormalWithDac(context, audio, "no output of the plan can open", plan, format)
        }
    }

    internal fun usbDirectAttached(): Boolean =
        appContextForApprovals?.let(UsbDirectDevices::manager)?.let(UsbDirectDevices::audioDevice) != null

    /** Opens exactly [candidate]. Trying anything else is the supervisor's business. */
    internal fun openCandidate(
        context: Context,
        audio: AudioManager,
        inputs: RoutingInputs,
        reopen: ReopenState,
        candidate: RouteCandidate,
        retrying: Boolean,
        onDirectDac: (DacId) -> Unit,
    ): BitPerfectTransport {
        val format = inputs.format
        finishClosingParkedUnderOpenLock()
        if (candidate.driver != BitPerfectDriver.USB_DIRECT) closeParked("${candidate.driver.name} takes over")
        return when (candidate.driver) {
            BitPerfectDriver.USB_DIRECT -> openUsbDirect(context, format, reopen, candidate.convert, retrying, onDirectDac)
            BitPerfectDriver.ANDROID_MIXER -> {
                if (Build.VERSION.SDK_INT < 34) throw BitPerfectTransportException("android_version")
                MixerTransport.open(
                    audio, format.sampleRate, format.channels, format.sourceBits, candidate.convert,
                )
            }
            BitPerfectDriver.AAUDIO_EXCLUSIVE -> {
                if (Build.VERSION.SDK_INT < 27) throw BitPerfectTransportException("android_version")
                ExclusiveTransport.open(
                    audio, format.sampleRate, format.channels, format.sourceBits, candidate.convert,
                    // The exact candidate has already answered for the track's own format.
                    skipExact = candidate.convert,
                )
            }
            BitPerfectDriver.DIRECT_PCM -> {
                if (Build.VERSION.SDK_INT < 29) throw BitPerfectTransportException("android_version")
                val wired = candidate.attachment.startsWith(WIRED_ATTACHMENT)
                val device = if (wired) {
                    ExclusiveTransport.wiredHiResDevice(audio)
                } else {
                    MixerTransport.usbDevice(audio)
                } ?: throw BitPerfectTransportException("exclusive_unavailable", kind = FailureKind.ROUTE_CHANGED)
                val resolvedProfile = requireNotNull(
                    if (wired) inputs.device.wired?.profile else inputs.device.androidUsb?.profile,
                )
                val routing = DirectRouting.of(
                    wired,
                    usbAttached = MixerTransport.usbDevice(audio) != null ||
                        UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null,
                    competing = inputs.device.hasBluetooth || inputs.device.selectedOutputKind != null,
                )
                val cachedWiredDepth = wired &&
                    candidate.channels == 2 &&
                    wiredCapabilities?.takeIf { it.key == wiredKey(device) }
                        ?.directRatesByDepth?.get(candidate.sampleRate)?.contains(candidate.bits) == true
                DirectAudioTrackTransport.open(
                    device = device,
                    rate = candidate.sampleRate,
                    channels = candidate.channels,
                    bits = candidate.bits,
                    routing = routing,
                    progressTimeoutMs = resolvedProfile.progressTimeoutMs,
                    allowFloat = resolvedProfile.allowFloatDirectPcm,
                    allowCachedFallback = cachedWiredDepth && routing == DirectRouting.REQUESTED,
                    unresolvedKind = DirectAudioTrackTransport.unresolvedFailureKind(cachedWiredDepth),
                    allowPowerSaving = resolvedProfile.allowPowerSavingDirectPcm,
                )
            }
        }
    }

    /** Opens Direct USB via `dev.usbdac` ([UsbdacDirectTransport]). */
    internal fun openUsbDirect(
        context: Context,
        format: StreamFormat,
        reopen: ReopenState,
        convert: Boolean,
        retrying: Boolean,
        onDirectDac: (DacId) -> Unit,
    ): BitPerfectTransport {
        val usb = UsbDirectDevices.manager(context)
        val device = usb?.let(UsbDirectDevices::audioDevice)
        if (usb == null || device == null) {
            throw BitPerfectTransportException("no_usb", kind = FailureKind.ROUTE_CHANGED)
        }
        synchronized(this) { openingDirect = DirectClaim(device.deviceId, usbIdsOf(device)) }
        val devKey = deviceKey(device)
        val prefs = DacCapabilityStore.capabilityPrefs(context)
        val id = usbDacId(device)
        val memory = dacMemory(context)
        val options = resolveUsbOptions(context, device)
        val (knownDsdCaps, requestedDsdMode) = format.dsdBitRate?.let { bitRate ->
            resolveDsdStateForDevice(context, device, bitRate, format.channels, options)
        } ?: (true to DsdTransportMode.NONE)
        if (format.dsdBitRate != null &&
            !rawDsdAllowedAfterPolicyChange(BitPerfectMode.USB_DIRECT, options.dsdMode, knownDsdCaps, requestedDsdMode)
        ) {
            noteRawDsdFailed()
            throw BitPerfectTransportException("dsd_unavailable", kind = FailureKind.FORMAT_REJECTED)
        }
        if (format.dsdBitRate == null || requestedDsdMode != DsdTransportMode.NONE) {
            retuneParked(context, format, reopen, convert, requestedDsdMode)?.let { (retuned, retunedId) ->
                retunedId?.let(onDirectDac)
                return retuned
            }
        }
        val capGen = capabilityResetGen
        val faultedDepth = reopen.failedDirectDepth.also { reopen.failedDirectDepth = null }
        val preferredDepth = if (!convert && format.dsdBitRate == null) {
            val savedDepth = loadPersistedPcmCapabilities(context, device, options.compatibilityMode)
                ?.preferredWireDepth(format.sampleRate, format.sourceBits)
            if (retrying) faultedDepth ?: savedDepth else savedDepth
        } else {
            null
        }
        // A level saved by an earlier version counts only up to the starting cap.
        val legacy = prefs.getFloat("$LEGACY_VOLUME_PREFIX$devKey", -1f)
            .takeIf { it > 0f && it <= 1f }?.coerceAtMost(DacMemory.START_CAP)
        var asked: VolumeKind? = null
        try {
            return UsbdacDirectTransport.open(
                context = context,
                device = device,
                rate = format.sampleRate,
                channels = format.channels,
                sourceBits = format.sourceBits,
                convert = convert,
                allowFixedVolume = isFixedVolumeApproved(context, device),
                savedLevel = { kind ->
                    asked = kind
                    memory.volume(id, kind) ?: memory.oldDirectVolume(id, legacy)
                },
                softwareVolume = wantsSoftwareVolume(context, device),
                options = options,
                keepAliveSpeaker = context.getSystemService(AudioManager::class.java)
                    ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    ?.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER },
                dsdBitRate = format.dsdBitRate,
                requestedDsdMode = requestedDsdMode,
                preferWiderContainer = retrying,
                preferredDepth = preferredDepth,
                onVolumeControlLost = {
                    synchronized(this) {
                        if (capabilityResetGen == capGen) hardwareVolumeFacts(context).noteUnusable(devKey)
                    }
                },
            ).also { direct ->
                val mfr = runCatching { device.manufacturerName }.getOrNull()
                    ?.takeIf(String::isNotBlank)
                    ?.let { " mfr=${OutputDiagnostics.sanitize(it, 24)}" }
                    .orEmpty()
                val prod = runCatching { device.productName }.getOrNull()
                    ?.takeIf(String::isNotBlank)
                    ?.let { " prod=${OutputDiagnostics.sanitize(it, 24)}" }
                    .orEmpty()
                val described = direct.capabilities
                com.music.bitchord.data.AppDiagnostics.noteUsbOpen(
                    "path=${if (retrying) "retry" else "fresh"} usb=${direct.usbIds}$mfr$prod ${direct.setupLabel}",
                    dacKey = direct.usbIds,
                ) { UsbdacTelemetry.layoutSummary(described) }
                persistUsbCapabilities(
                    context = context,
                    device = device,
                    capabilities = direct.capabilities,
                    noteVolume = { dac ->
                        noteOpened(
                            dac = dac,
                            control = direct.volume != null || (direct.leavesVolumeAlone && direct.listsVolumeControl),
                            kept = direct.keptStartupVolume,
                            ignored = direct.leavesVolumeAlone,
                        )
                    },
                    compatibilityMode = options.compatibilityMode,
                    expectedResetGen = capGen,
                )
                val kind = directKind(direct)
                // An old level moves only to a control that actually took it.
                if (kind == asked) {
                    memory.adoptOldVolume(id, kind, legacy)
                    prefs.edit().remove("$LEGACY_VOLUME_PREFIX$devKey").apply()
                }
                onDirectDac(id)
            }
        } catch (failed: BitPerfectTransportException) {
            val volumeAnswer = failed.usbFailure?.let { answerMissingVolume(context, device, reopen, it) }
            if (failed.usbFailure == UsbFailureClass.VOLUME && volumeAnswer == UsbFailureClass.DENIED) {
                // Android plays next, and must not find the DAC turned down.
                UsbdacDirectTransport.restoreOwnLevel(context, device, options)
            }
            val error = if (volumeAnswer == failed.usbFailure) {
                failed
            } else {
                BitPerfectTransportException(
                    failed.message.orEmpty(), failed, failed.kind, failed.awaitsHandback, failed.retrySame, volumeAnswer,
                )
            }
            if (error.awaitsHandback &&
                (error.message == UsbdacDirectTransport.CLOSING_MESSAGE ||
                    error.message == UsbdacDirectTransport.CANNOT_OPEN_MESSAGE)
            ) {
                val retryMs = UsbHandback.CLOSING_RETRY_MS
                handback.start(retryMs)
                val now = android.os.SystemClock.elapsedRealtime()
                reopen.androidPollAtMs = now + retryMs
                if (retrying || reopen.policyReopenDirect) {
                    reopen.directRetryAtMs = now + retryMs
                }
            } else if (error.awaitsHandback) {
                handback.start(UsbHandback.FAILED_CLAIM_SETTLE_MS)
                val isProtocolFailure = error.message == UsbdacDirectTransport.TRANSFER_FAILED ||
                    error.message == UsbdacDirectTransport.CLOCK_UNVERIFIED_MESSAGE ||
                    error.usbFailure == UsbFailureClass.NOT_READY
                if (isProtocolFailure && options.compatibilityMode == UsbCompatibilityMode.STANDARD) {
                    // A DAC that needs more time gets it from Extended compatibility on the next claim.
                    recordStandardModeProtocolFailure(
                        context = context,
                        device = device,
                        usbIds = "${UsbdacTelemetry.hex4(device.vendorId)}:${UsbdacTelemetry.hex4(device.productId)}",
                        reason = error.message.orEmpty(),
                    )
                }
                synchronized(this) {
                    // Preserve any armed directHandbackCap from an earlier Direct USB close so
                    // an Android fallback after a failed reopen still softens volume once.
                    androidMixerSessionLevel = null
                    volumeState.leave(VolumeKind.ANDROID_MEDIA)
                    publishMediaVolume()
                }
            }
            throw error
        }
    }

    internal data class VolumeTarget(val transport: BitPerfectTransport, val dac: DacId, val kind: VolumeKind)
    @Volatile internal var volumeTarget: VolumeTarget? = null

    internal val volumeState = VolumeState()

    internal fun useVolumeMemory(dac: DacId, kind: VolumeKind) {
        if (volumeState.use(VolumeState.Memory(dac, kind))) {
            Log.i(TAG, "Volume memory: $kind (was ${volumeState.last?.kind ?: "none"})")
        }
    }

    internal fun directKind(transport: UsbdacDirectTransport) =
        if (transport.volume != null) VolumeKind.DIRECT_HARDWARE else VolumeKind.DIRECT_SOFTWARE

    /** The app's own volume and pre-computed gain for an open bit-perfect mixer output. */
    internal data class SinkVolume(
        val transport: BitPerfectTransport,
        val level: Float,
        val gain: Double,
        val dbSteps: FloatArray?,
    ) {
        fun withLevel(next: Float): SinkVolume = of(transport, next, dbSteps)

        companion object {
            fun of(transport: BitPerfectTransport, level: Float, dbSteps: FloatArray?): SinkVolume {
                val gain = MediaVolumeCurve.gainForTable(level, dbSteps)
                return SinkVolume(transport, level, gain, dbSteps)
            }
        }
    }
    @Volatile internal var sinkVolume: SinkVolume? = null

    /** Cached validated `STREAM_MUSIC` dB tables keyed by (deviceType, maxIndex); empty array = invalid. */
    internal val mixerDbTableCache = java.util.concurrent.ConcurrentHashMap<Pair<Int, Int>, FloatArray>()

    internal val _volumeEvents = MutableStateFlow(0)

    /** Counts every change of a volume in force, so a screen reads Android's again. */
    val volumeEvents: StateFlow<Int> = _volumeEvents.asStateFlow()

    internal fun publishMediaVolume() {
        _volumeEvents.value += 1
    }

    internal val directHandbackCap = DirectHandbackCap()

    /**
     * Preserves an explicit listener adjustment made inside `ANDROID_MIXER` across same-device
     * sample-rate reopens until Android's own `STREAM_MUSIC` moves or the DAC disconnects.
     */
    internal data class AndroidMixerSessionLevel(
        val usbDeviceId: Int,
        val level: Float,
        val streamIndex: Int,
        val streamMuted: Boolean,
    )
    @Volatile internal var androidMixerSessionLevel: AndroidMixerSessionLevel? = null

    /**
     * Resolves a one-time lower-only Android `STREAM_MUSIC` step when handing a DAC from Direct USB
     * back to Android. Returns null when fixed-volume, invalid, at/above 100%, or Android is already
     * at or below Direct USB's level.
     */
    internal val memoryLock = Any()
    @Volatile internal var memoryInstance: DacMemory? = null

    internal const val MIN_UNSUPPORTED_WARMUP_MS = 1_500L

    /**
     * What a USB DAC was last given its lead-in silence for: the format on the
     * wire, which is what the DAC switches on. A 16-bit track kept on a 24-bit
     * setup is no switch.
     */
    internal data class LeadFormat(
        val dac: String,
        val driver: BitPerfectDriver,
        val sampleRate: Int,
        val outputBits: Int,
        val validBits: Int,
    )

    /** The DAC behind the open transport; null on an output that gets no lead-in. */
    @Volatile internal var leadTarget: Pair<BitPerfectTransport, DacId>? = null
    internal var leadDue: Pair<BitPerfectTransport, LeadFormat>? = null
    internal var leadHeard: LeadFormat? = null

    internal val _leadInChoice = MutableStateFlow<Int?>(null)

    /** The attached USB DAC's lead-in silence in milliseconds; null without one. */
    val leadInChoice: StateFlow<Int?> = _leadInChoice.asStateFlow()

    internal class Parked(
        val transport: UsbdacDirectTransport,
        val requester: Any,
        val policy: ActiveUsbPolicy?,
        val expiry: ScheduledFuture<*>,
    ) {
        /** Held through a pause: no stream, no guards, and the volume keys are the phone's. */
        @Volatile var resting = false
    }

    @Volatile internal var parkedStream: Parked? = null
    internal val closingParkedStreams = ArrayDeque<Parked>()
    internal val parked: UsbdacDirectTransport? get() = parkedStream?.transport

    /** The DAC whose volume is ReChord's to change: a resting one leaves that to the phone. */
    internal val volumeDac: UsbdacDirectTransport?
        get() = (active as? UsbdacDirectTransport) ?: parkedStream?.takeUnless { it.resting }?.transport
    internal val parkTimer by lazy {
        Executors.newSingleThreadScheduledExecutor { Thread(it, "ReChord-DAC-park").apply { isDaemon = true } }
    }

    internal val _reconnectOnRateChange = MutableStateFlow<Boolean?>(null)

    /** Whether the attached USB DAC is released between formats; null without one. */
    val reconnectOnRateChange: StateFlow<Boolean?> = _reconnectOnRateChange.asStateFlow()

    internal val _usbDsdModeChoice = MutableStateFlow(AppSettings.usbDsdMode.value)
    val usbDsdModeChoice: StateFlow<UsbDsdMode> = _usbDsdModeChoice.asStateFlow()

    internal val _usbCompatibilityChoice = MutableStateFlow(AppSettings.usbCompatibilityMode.value)
    val usbCompatibilityChoice: StateFlow<UsbCompatibilityMode> = _usbCompatibilityChoice.asStateFlow()

    internal val _usbStrictClockChoice = MutableStateFlow(AppSettings.usbStrictClockVerification.value)
    val usbStrictClockChoice: StateFlow<Boolean> = _usbStrictClockChoice.asStateFlow()

    internal val _usbSoftwareVolumeChoice = MutableStateFlow(false)

    /** Software volume chosen for the attached DAC although it has a volume control of its own. */
    val usbSoftwareVolumeChoice: StateFlow<Boolean> = _usbSoftwareVolumeChoice.asStateFlow()

    internal val _usbBufferProfileChoice = MutableStateFlow(AppSettings.usbBufferProfile.value)
    val usbBufferProfileChoice: StateFlow<UsbBufferProfile> = _usbBufferProfileChoice.asStateFlow()

    internal var driverDac: String? = null

    /** Applies the USB driver saved for a newly connected DAC, or the default without one. */
    @Synchronized
    fun release(requester: Any) {
        if (openingRequester === requester) {
            openCancelledByRelease = true
        }
        if (owner !== requester) return
        val releasedDirect = active as? UsbdacDirectTransport
        if (releasedDirect != null) letGoOfUsb(releasedDirect)
        val leftMixer = active?.driver == BitPerfectDriver.ANDROID_MIXER
        leasedStatus = null
        owner = null
        active = null
        volumeTarget = null
        sinkVolume = null
        activeUsbPolicy = null
        if (leftMixer) {
            volumeState.leave(VolumeKind.ANDROID_MEDIA)
            publishMediaVolume()
        }
        publishVolume(null)
        DacVolume.onSoftwareLevel(null)
        noteHeldLocked()
    }

    /**
     * Sets the DAC's own volume while direct USB output is open. Requests
     * arrive as fast as a slider moves; only the latest pending one is sent.
     */
    @Synchronized
    internal fun reportNormalOutput(context: Context, format: StreamFormat) {
        if (directHandbackCap.isPending) {
            applyDirectHandbackCapIfDue(context)
        }
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        if (effectiveConfiguredMode() == BitPerfectMode.OFF || owner != null || _status.value.active) return
        val inputs = routingInputs(context, audio, format)
        val plan = plan(context, inputs)
        if (plan.mode == BitPerfectMode.OFF) return
        if (plan.skipped.isNotEmpty()) Log.i(TAG, "Normal output for $format: ${plan.skipped}")
        if (plan.mode == BitPerfectMode.USB_ANDROID && Build.VERSION.SDK_INT >= 34) {
            val device = MixerTransport.usbDevice(audio) ?: return
            val profiles = MixerTransport.bitPerfectProfiles(audio, device)
            val mixerMatches = inputs.device.androidUsb?.let {
                if (inputs.settings.convert) it.mixerConverted else it.mixerExact
            } == true
            val reason = when {
                profiles == null -> ANDROID_MIXER_REJECTED
                profiles.isEmpty() -> NO_ANDROID_MIXER_PROFILE
                !mixerMatches -> ANDROID_MIXER_FORMAT_MISMATCH
                else -> null
            }
            if (reason != null) {
                Log.i(TAG, "Android USB fallback ($reason) for $format on ${device.productName}; profiles=$profiles")
                publish(Status(fallbackReason = reason))
            }
        }
    }

    internal var statusOwner: Any? = null
    internal var audiblePlayerToken: Any? = null
    internal var leasedStatus: LeasedStatus? = null

    internal data class LeasedStatus(val requester: Any, val player: Any?, val status: Status)

    @Synchronized
    fun setAudiblePlayer(token: Any?) {
        if (audiblePlayerToken === token) return
        audiblePlayerToken = token
        val current = leasedStatus?.takeIf {
            it.player === token && it.requester === owner && it.status.generation == active?.generation
        }
        statusOwner = current?.requester
        publish(current?.status ?: Status())
    }

    @Synchronized
    internal fun publishScoped(status: Status, requester: Any, playerToken: Any?) {
        if (owner != null && owner !== requester) return
        if (status.generation != null && active?.generation != status.generation) return
        if (owner === requester) leasedStatus = LeasedStatus(requester, playerToken, status)
        if (playerToken !== audiblePlayerToken) return
        statusOwner = requester
        publish(status)
    }

    @Synchronized
    internal fun clearScoped(requester: Any, playerToken: Any?) {
        if (playerToken !== audiblePlayerToken || statusOwner !== requester) return
        publishIdle()
    }

    @Synchronized
    internal fun reportForPlayer(context: Context, format: StreamFormat, playerToken: Any?) {
        if (playerToken === audiblePlayerToken) reportNormalOutput(context, format)
    }

    internal fun publish(status: Status) {
        _status.value = status
        recomputeReady()
    }

    /** Clears an active status, leaving a fallback reason in place for the settings row. */
    internal fun publishIdle() {
        val current = _status.value
        if ((current.active || current.openingUsb) && current.fallbackReason == null) _status.value = Status()
        recomputeReady()
    }


    fun invalidateWiredCapabilities(context: Context) = invalidateWiredCapabilitiesImpl(context)
    fun onBuiltInDacModeChanged(context: Context) = onBuiltInDacModeChangedImpl(context)

    fun watch(context: Context) = watchImpl(context)
    internal fun isCarProjectionNow(context: Context, audio: AudioManager?): Boolean = isCarProjectionNowImpl(context, audio)
    internal fun resolveEffectiveMode(
    configuredMode: BitPerfectMode,
    selectedOutputKind: AudioRouting.Kind?,
    hasUsbDirectDevice: Boolean,
    hasAndroidUsbDevice: Boolean,
    hasWiredHiResDevice: Boolean,
    hasBluetoothOutput: Boolean,
    sdkInt: Int = Build.VERSION.SDK_INT,
    wiredHiResDriver: com.music.bitchord.data.settings.WiredHiResDriver = AppSettings.wiredHiResDriver.value,
    newestOutputKind: AudioRouting.Kind? = null,
    isCarProjection: Boolean = false,
    remoteSpeakerActive: Boolean = false,
): BitPerfectMode = resolveEffectiveModeImpl(configuredMode, selectedOutputKind, hasUsbDirectDevice, hasAndroidUsbDevice, hasWiredHiResDevice, hasBluetoothOutput, sdkInt, wiredHiResDriver, newestOutputKind, isCarProjection, remoteSpeakerActive)
    fun refreshReady(context: Context) = refreshReadyImpl(context)
    internal fun shouldClearPlannedSkips(
    plannedMode: BitPerfectMode?,
    plannedAndroidUsbId: Int?,
    currentMode: BitPerfectMode,
    currentAndroidUsbId: Int?,
): Boolean = shouldClearPlannedSkipsImpl(plannedMode, plannedAndroidUsbId, currentMode, currentAndroidUsbId)
    internal fun visibleBlockReason(
    reason: DirectUsbBlockReason?,
    bitPerfectMode: BitPerfectMode,
    hasActiveTrack: Boolean,
): DirectUsbBlockReason? = visibleBlockReasonImpl(reason, bitPerfectMode, hasActiveTrack)
    internal fun filterPlanSkipsForBlockReason(
    mode: BitPerfectMode,
    plan: RoutePlan,
    androidMixerConverted: Boolean,
): List<SkipReason> = filterPlanSkipsForBlockReasonImpl(mode, plan, androidMixerConverted)
    internal fun resolveBlockReason(
    configuredMode: BitPerfectMode,
    dolbyAtmos: Boolean,
    effectiveMode: BitPerfectMode,
    statusActive: Boolean,
    activeDriver: String?,
    nativeAvailable: Boolean,
    isCarProjection: Boolean,
    selectedOutputKind: AudioRouting.Kind?,
    newestOutputKind: AudioRouting.Kind?,
    hasUsbDirectDevice: Boolean,
    hasAndroidUsbDevice: Boolean,
    hasWiredHiResDevice: Boolean,
    wiredHiResDriver: com.music.bitchord.data.settings.WiredHiResDriver,
    directPermitted: Boolean,
    volumeApprovalNeeded: Boolean,
    systemOutputHold: Boolean,
    lastChannels: Int?,
    lastPlanSkips: List<SkipReason>,
    remoteSpeakerActive: Boolean = false,
    statusExact: Boolean = false,
    statusDacLimited: Boolean = false,
): DirectUsbBlockReason? = resolveBlockReasonImpl(configuredMode, dolbyAtmos, effectiveMode, statusActive, activeDriver, nativeAvailable, isCarProjection, selectedOutputKind, newestOutputKind, hasUsbDirectDevice, hasAndroidUsbDevice, hasWiredHiResDevice, wiredHiResDriver, directPermitted, volumeApprovalNeeded, systemOutputHold, lastChannels, lastPlanSkips, remoteSpeakerActive, statusExact, statusDacLimited)
    fun forContext(context: Context, playerToken: Any? = null): BitPerfectOutputs = forContextImpl(context, playerToken)
    fun retryDirectUsb(context: Context) = retryDirectUsbImpl(context)
    fun enableFormatMatching(context: Context) = enableFormatMatchingImpl(context)

    fun usbAccessSignature(context: Context): String? = usbAccessSignatureImpl(context)
    fun approveFixedVolume(context: Context) = approveFixedVolumeImpl(context)
    fun requestCurrentFixedVolumeApproval(context: Context? = null) = requestCurrentFixedVolumeApprovalImpl(context)
    fun dismissFixedVolumeApproval() = dismissFixedVolumeApprovalImpl()
    fun revokeFixedVolume(context: Context) = revokeFixedVolumeImpl(context)
    internal fun resolveDirectHandbackTargetIndex(
    currentIndex: Int,
    maxIndex: Int,
    directLevel: Float,
    isVolumeFixed: Boolean,
): Int? = resolveDirectHandbackTargetIndexImpl(currentIndex, maxIndex, directLevel, isVolumeFixed)
    internal fun resolveAndroidMixerInitialLevel(
    isVolumeFixed: Boolean,
    currentStreamVolume: Int?,
    maxStreamVolume: Int?,
    isStreamMuted: Boolean,
    directHandbackCap: Float?,
    sessionLevel: Float?,
    sessionMatchesStream: Boolean,
): Float = resolveAndroidMixerInitialLevelImpl(isVolumeFixed, currentStreamVolume, maxStreamVolume, isStreamMuted, directHandbackCap, sessionLevel, sessionMatchesStream)
    internal fun shouldPersistFailure(candidate: RouteCandidate): Boolean = shouldPersistFailureImpl(candidate)
    fun chooseLeadIn(context: Context, millis: Int) = chooseLeadInImpl(context, millis)
    fun setSoftwareVolume(level: Float) = setSoftwareVolumeImpl(level)
    fun setHardwareVolume(db: Double) = setHardwareVolumeImpl(db)
    fun setHardwareMute(muted: Boolean) = setHardwareMuteImpl(muted)

    internal fun captureLiveFeedbackTrace(): String? = captureLiveFeedbackTraceImpl()
    fun chooseUsbDsdMode(context: Context, mode: UsbDsdMode) = chooseUsbDsdModeImpl(context, mode)
    fun chooseUsbCompatibilityMode(context: Context, mode: UsbCompatibilityMode) = chooseUsbCompatibilityModeImpl(context, mode)
    fun chooseUsbStrictClockVerification(context: Context, strict: Boolean) = chooseUsbStrictClockVerificationImpl(context, strict)
    fun chooseUsbBufferProfile(context: Context, profile: UsbBufferProfile) = chooseUsbBufferProfileImpl(context, profile)
    fun chooseUsbSoftwareVolume(context: Context, enabled: Boolean) = chooseUsbSoftwareVolumeImpl(context, enabled)
    fun chooseRateSwitching(context: Context, reconnect: Boolean) = chooseRateSwitchingImpl(context, reconnect)
    fun chooseUsbDriver(context: Context, driver: BitPerfectMode) = chooseUsbDriverImpl(context, driver)
    internal fun knowsDirectDac(context: Context): Boolean = knowsDirectDacImpl(context)
    fun resetSavedDacSettings(context: Context) = resetSavedDacSettingsImpl(context)
}
