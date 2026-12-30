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


internal fun BitPerfectOutput.watchImpl(context: Context) {
    synchronized(this) {
        if (watching) return
        watching = true
        val app = context.applicationContext
        DeviceProfiles.init(app)
        app.contentResolver.registerContentObserver(
            android.provider.Settings.System.CONTENT_URI,
            true,
            object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = onMediaVolumeChanged(app)
            },
        )
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                app,
                object : android.content.BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: android.content.Intent) {
                        if (intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) == AudioManager.STREAM_MUSIC) {
                            onMediaVolumeChanged(app)
                        }
                    }
                },
                android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
                androidx.core.content.ContextCompat.RECEIVER_EXPORTED,
            )
        }
        // Device changes are the playback service's to report, once it has noted
        // which output arrived: [refreshReady] depends on that order.
        refreshReady(app)
    }
}


internal fun BitPerfectOutput.selectedOutputKind(audio: AudioManager?): AudioRouting.Kind? {
    // Remembered with the pick: Direct USB hides the picked DAC from Android.
    AudioRouting.selectedKind?.let { return it }
    val selectedId = AudioRouting.selectedId.value ?: return null
    val allOutputs = audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) ?: return null
    val device = allOutputs.firstOrNull { it.id == selectedId } ?: return null
    return AudioRouting.kindOf(device, allOutputs)
}

internal fun BitPerfectOutput.hasBluetoothOutput(audio: AudioManager?): Boolean =
    audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.any {
        AudioRouting.kindOf(it.type) == AudioRouting.Kind.BLUETOOTH
    } == true

internal fun BitPerfectOutput.isCarProjectionNowImpl(context: Context, audio: AudioManager?): Boolean =
    isCarProjection(context, audio)

internal fun BitPerfectOutput.isCarProjection(context: Context, audio: AudioManager?): Boolean =
    AudioRouting.refreshCarMode(context, audio)

/**
 * Resolves the active bit-perfect driver for the user's configured mode,
 * automatically engaging built-in Hi-Res (AAudio Exclusive) on wired/DAP
 * outputs when no USB DAC is routed, following the Audio Output
 * Picker and then the newest connection.
 */
internal fun BitPerfectOutput.resolveEffectiveModeImpl(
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
): BitPerfectMode = com.music.bitchord.playback.audio.AudioPathPlanner.resolveEffectiveBitPerfectMode(
    configuredMode = configuredMode,
    wiredHiResDriver = wiredHiResDriver,
    selectedOutputKind = selectedOutputKind,
    newestOutputKind = newestOutputKind,
    hasUsbDirectDevice = hasUsbDirectDevice,
    hasAndroidUsbDevice = hasAndroidUsbDevice,
    hasWiredHiResDevice = hasWiredHiResDevice,
    hasBluetoothOutput = hasBluetoothOutput,
    sdkInt = sdkInt,
    isCarProjection = isCarProjection,
    remoteSpeakerActive = remoteSpeakerActive,
)

internal fun BitPerfectOutput.effectiveConfiguredMode(): BitPerfectMode = AppSettings.effectiveBitPerfectMode()

internal fun BitPerfectOutput.resolveEffectiveMode(context: Context, audio: AudioManager?): BitPerfectMode {
    val carProjection = isCarProjection(context, audio)
    val configuredMode = effectiveConfiguredMode()
    if (configuredMode == BitPerfectMode.OFF || AudioRouting.remoteSpeakerActive) return BitPerfectMode.OFF
    // A DAC that is waited for still counts, so nothing else is switched to meanwhile.
    val hasDirect = dacReturn.open ||
        UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null
    val hasAndroidUsb = Build.VERSION.SDK_INT >= 34 && audio?.let(MixerTransport::usbDevice) != null
    val hasWired = audio?.let(ExclusiveTransport::wiredHiResDevice) != null
    return resolveEffectiveMode(
        configuredMode = configuredMode,
        selectedOutputKind = selectedOutputKind(audio),
        newestOutputKind = AudioRouting.newestKind,
        hasUsbDirectDevice = hasDirect,
        hasAndroidUsbDevice = hasAndroidUsb,
        hasWiredHiResDevice = hasWired,
        hasBluetoothOutput = hasBluetoothOutput(audio),
        isCarProjection = carProjection,
        remoteSpeakerActive = AudioRouting.remoteSpeakerActive,
    )
}

internal fun BitPerfectOutput.refreshReadyImpl(context: Context) {
    synchronized(this) {
        appContextForApprovals = context.applicationContext
        val audio = context.getSystemService(AudioManager::class.java)
        val mode = resolveEffectiveMode(context, audio)
        effectiveMode = mode
        val usbSettings = syncRouteMemory(context, audio)
        ensureWiredCapabilities(context, audio)
        val androidUsb = if (mode == BitPerfectMode.USB_ANDROID && Build.VERSION.SDK_INT >= 34) {
            audio?.let(MixerTransport::usbDevice)
        } else null
        if (mode != lastOutputMode || androidUsb?.id != lastAndroidUsbId) {
            if (active == null) _status.value = BitPerfectOutput.Status()
            lastOutputMode = mode
            lastAndroidUsbId = androidUsb?.id
        }
        if (shouldClearPlannedSkips(lastPlannedMode, lastPlannedAndroidUsbId, mode, androidUsb?.id)) {
            clearPlannedSkipsLocked()
        }
        val attached = when (mode) {
            BitPerfectMode.OFF -> false
            BitPerfectMode.USB_ANDROID -> Build.VERSION.SDK_INT >= 34 && audio != null && androidUsb != null && (
                !MixerTransport.bitPerfectProfiles(audio, androidUsb).isNullOrEmpty() ||
                    (mediaTargetsUsb(audio) && run {
                        val allowFloat = DeviceProfiles.forUsbOutput(
                            androidUsb.productName?.toString().orEmpty(),
                        ).allowFloatDirectPcm
                        DirectAudioTrackTransport.candidateDepths(allowFloat = allowFloat).any {
                            DirectAudioTrackTransport.supports(48_000, 2, it, allowFloat = allowFloat) ||
                                DirectAudioTrackTransport.supports(44_100, 2, it, allowFloat = allowFloat)
                        }
                    }) ||
                    (androidWarmupSince()?.let { it in 0 until AndroidWarmup.WINDOW_MS } == true)
                )
            // Android's own driver lets go of the DAC while this one streams,
            // so it is looked for as a USB device, not an audio output.
            BitPerfectMode.USB_DIRECT ->
                dacReturn.open || UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null
            BitPerfectMode.DAP_EXCLUSIVE -> Build.VERSION.SDK_INT >= 27 &&
                audio?.let(ExclusiveTransport::wiredHiResDevice) != null
        }
        this.attached = attached
        refreshDacAttached(context)
        val directDevice = if (mode == BitPerfectMode.USB_DIRECT) {
            UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
        } else null
        applySavedDriver(context, audio)
        refreshLeadIn(context, audio)
        refreshRateSwitching(context)
        refreshUsbOptions(context)
        // A parked claim lasts only while Direct USB would still open it the same way.
        val staleParked = parkedStream?.let { held ->
            if (!isParkedPolicyCurrent(held)) detachParkedLocked("the output settings changed") { it === held } else null
        }
        closeParkedAsync(staleParked)
        // Drop transient per-attachment volume handoff state when the USB DAC leaves;
        // if Direct USB handed back a still-attached DAC (including focus-loss or idle
        // release) and Android has now reclaimed it, apply the one-time soft cap once.
        if (!usbDacPresent(context)) {
            clearUsbAndroidVolumeState()
        } else if (directHandbackCap.isPending && !normalOutputPending(context)) {
            applyDirectHandbackCapIfDue(context)
        }
        refreshFixedVolumeDevice(context, directDevice)
        val direct = active as? UsbdacDirectTransport
        val attachment = usbSettings.attachment
        if (directDevice != null && direct != null && direct.usbDeviceId == directDevice.deviceId &&
            attachment != null && attachment.matches(directDevice) && attachment.permitted &&
            OutputRoutePlanner.volumeMode(
                direct.volume != null, usbSettings.softwareVolume, attachment.fixedApproved,
            ) == null
        ) {
            offerFixedVolumeApproval()
        }
        recomputeReady()
    }
}


internal fun BitPerfectOutput.recomputeReady() {
    _ready.value = effectiveMode != BitPerfectMode.OFF && !routeExhausted &&
        (attached || _status.value.active)
    recomputeBlockReasonLocked()
}


internal fun BitPerfectOutput.clearPlannedSkipsLocked() {
    lastPlannedChannels = null
    lastDirectPlanSkips = emptyList()
    lastPlannedMode = null
    lastPlannedAndroidUsbId = null
}

internal fun BitPerfectOutput.shouldClearPlannedSkipsImpl(
    plannedMode: BitPerfectMode?,
    plannedAndroidUsbId: Int?,
    currentMode: BitPerfectMode,
    currentAndroidUsbId: Int?,
): Boolean = plannedMode != null &&
    (plannedMode != currentMode || plannedAndroidUsbId != currentAndroidUsbId)

/**
 * Single source of truth for displaying [DirectUsbBlockReason] across Audio Pipeline,
 * Settings fidelity cards, and Bit-Perfect rows: hides all reasons when Bit-Perfect is OFF
 * and hides per-track reasons (`UNSUPPORTED_FORMAT`, `MULTICHANNEL`) when no track is active.
 */
internal fun BitPerfectOutput.visibleBlockReasonImpl(
    reason: DirectUsbBlockReason?,
    bitPerfectMode: BitPerfectMode,
    hasActiveTrack: Boolean,
): DirectUsbBlockReason? = reason.takeIf {
    bitPerfectMode != BitPerfectMode.OFF &&
        (hasActiveTrack || (it != DirectUsbBlockReason.UNSUPPORTED_FORMAT && it != DirectUsbBlockReason.MULTICHANNEL))
}

internal fun BitPerfectOutput.filterPlanSkipsForBlockReasonImpl(
    mode: BitPerfectMode,
    plan: RoutePlan,
    androidMixerConverted: Boolean,
): List<SkipReason> = when {
    mode == BitPerfectMode.USB_DIRECT ->
        plan.skipped.filter { it.driver == BitPerfectDriver.USB_DIRECT }.map { it.reason }
    mode == BitPerfectMode.USB_ANDROID && plan.candidates.isEmpty() ->
        plan.skipped.mapNotNull { skip ->
            if (skip.reason == SkipReason.UNSUPPORTED && !androidMixerConverted) null
            else skip.reason
        }
    else -> emptyList()
}

/** Pure JVM-testable resolver for all 11 Bit-Perfect / Direct USB gates. */
internal fun BitPerfectOutput.resolveBlockReasonImpl(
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
): DirectUsbBlockReason? {
    if (configuredMode == BitPerfectMode.OFF || remoteSpeakerActive) return null
    if (dolbyAtmos) return DirectUsbBlockReason.DOLBY_ATMOS
    if (statusActive) {
        if (configuredMode != BitPerfectMode.USB_DIRECT ||
            activeDriver == BitPerfectDriver.USB_DIRECT.label ||
            (statusExact && !statusDacLimited)
        ) {
            return null
        }
        return when {
            hasUsbDirectDevice && !directPermitted -> DirectUsbBlockReason.PERMISSION_NEEDED
            hasUsbDirectDevice && volumeApprovalNeeded -> DirectUsbBlockReason.VOLUME_APPROVAL_NEEDED
            else -> null
        }
    }
    if (isCarProjection) return DirectUsbBlockReason.CAR_PROJECTION
    if (configuredMode == BitPerfectMode.USB_DIRECT) {
        if (!nativeAvailable) return DirectUsbBlockReason.NATIVE_UNAVAILABLE
        val activeKind = selectedOutputKind ?: newestOutputKind
        if (activeKind != null && activeKind != AudioRouting.Kind.USB && (hasUsbDirectDevice || hasAndroidUsbDevice)) {
            return DirectUsbBlockReason.NON_USB_OUTPUT
        }
        if (!hasUsbDirectDevice && hasAndroidUsbDevice) {
            return DirectUsbBlockReason.USB_HOST_UNAVAILABLE
        }
        if (hasUsbDirectDevice) {
            if (!directPermitted) return DirectUsbBlockReason.PERMISSION_NEEDED
            if (volumeApprovalNeeded) return DirectUsbBlockReason.VOLUME_APPROVAL_NEEDED
        }
    }
    if (hasWiredHiResDevice && !hasUsbDirectDevice && !hasAndroidUsbDevice &&
        wiredHiResDriver == com.music.bitchord.data.settings.WiredHiResDriver.STANDARD_AUDIO_TRACK
    ) {
        return DirectUsbBlockReason.WIRED_STANDARD_SELECTED
    }
    val routeKind = selectedOutputKind ?: newestOutputKind
    if ((hasUsbDirectDevice || hasAndroidUsbDevice) &&
        effectiveMode == BitPerfectMode.OFF && routeKind != null &&
        routeKind != AudioRouting.Kind.USB &&
        !(routeKind == AudioRouting.Kind.WIRED && hasWiredHiResDevice)
    ) {
        return DirectUsbBlockReason.NON_USB_OUTPUT
    }
    if (hasUsbDirectDevice || hasAndroidUsbDevice) {
        if (lastChannels != null && lastChannels > 2) return DirectUsbBlockReason.MULTICHANNEL
        if (systemOutputHold) return DirectUsbBlockReason.TEMPORARY_HOLD
        if (SkipReason.VOLUME_APPROVAL_NEEDED in lastPlanSkips) return DirectUsbBlockReason.VOLUME_APPROVAL_NEEDED
        if (SkipReason.PERMISSION_NEEDED in lastPlanSkips) return DirectUsbBlockReason.PERMISSION_NEEDED
        if (SkipReason.UNSUPPORTED in lastPlanSkips) return DirectUsbBlockReason.UNSUPPORTED_FORMAT
        if (SkipReason.FAILED in lastPlanSkips || SkipReason.STALLED in lastPlanSkips) {
            return DirectUsbBlockReason.TEMPORARY_HOLD
        }
    }
    return null
}

internal fun BitPerfectOutput.recomputeBlockReasonLocked() {
    val configuredMode = AppSettings.bitPerfectMode.value
    val dolbyAtmos = AppSettings.dolbyAtmos.value
    if (configuredMode == BitPerfectMode.OFF) {
        _directUsbBlockReason.value = null
        return
    }
    if (dolbyAtmos) {
        _directUsbBlockReason.value = DirectUsbBlockReason.DOLBY_ATMOS
        return
    }
    val status = _status.value
    if (status.active &&
        (configuredMode != BitPerfectMode.USB_DIRECT ||
            status.driver == BitPerfectDriver.USB_DIRECT.label ||
            (status.exact && !status.dacLimited))
    ) {
        _directUsbBlockReason.value = null
        return
    }
    val ctx = appContextForApprovals
    val audio = ctx?.getSystemService(AudioManager::class.java)
    val usbManager = ctx?.let(UsbDirectDevices::manager)
    val directDevice = usbManager?.let(UsbDirectDevices::audioDevice)
    val hasDirect = directDevice != null
    val hasAndroidUsb = audio?.let(MixerTransport::usbDevice) != null
    val hasWired = audio?.let(ExclusiveTransport::wiredHiResDevice) != null
    val directPermitted = directDevice != null && usbManager.hasPermission(directDevice)
    val hardwareKnownMissing = ctx != null && directDevice != null && !mayUseHardwareVolume(ctx, directDevice)
    val volumeApprovalNeeded = ctx != null && directDevice != null &&
        hardwareKnownMissing &&
        !wantsSoftwareVolume(ctx, directDevice) &&
        !isFixedVolumeApproved(ctx, directDevice)
    _directUsbBlockReason.value = resolveBlockReason(
        configuredMode = configuredMode,
        dolbyAtmos = false,
        effectiveMode = effectiveMode,
        statusActive = status.active,
        activeDriver = status.driver,
        nativeAvailable = UsbdacNativeGuard.available,
        isCarProjection = ctx != null && isCarProjection(ctx, audio),
        selectedOutputKind = selectedOutputKind(audio),
        newestOutputKind = AudioRouting.newestKind,
        hasUsbDirectDevice = hasDirect,
        hasAndroidUsbDevice = hasAndroidUsb,
        hasWiredHiResDevice = hasWired,
        wiredHiResDriver = AppSettings.wiredHiResDriver.value,
        directPermitted = directPermitted,
        volumeApprovalNeeded = volumeApprovalNeeded,
        systemOutputHold = systemOutputOnly,
        lastChannels = lastPlannedChannels,
        lastPlanSkips = lastDirectPlanSkips,
        remoteSpeakerActive = AudioRouting.remoteSpeakerActive,
        statusExact = status.exact,
        statusDacLimited = status.dacLimited,
    )
}

/** The last stereo plan offered nothing exclusive. */

internal fun BitPerfectOutput.forContextImpl(context: Context, playerToken: Any? = null): BitPerfectOutputs {
    val app = context.applicationContext
    val supervisor = OutputSupervisor(routeMemory)
    val reopen = BitPerfectOutput.ReopenState(usbArrival.mixerOnly, wiredMixerOnly).apply { seenDetachGen = detachGeneration }
    return object : BitPerfectOutputs {
        override fun canOpen(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) =
            canOpen(app, sampleRate, channels, sourceBits, requester)

        override fun canOpenRawDsd(dsdBitRate: Int, channels: Int, requester: Any) =
            canOpenRawDsd(app, dsdBitRate, channels, requester)

        override fun open(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) =
            open(app, supervisor, reopen, StreamFormat(sampleRate, channels, sourceBits), requester)

        override fun openRawDsd(dsdBitRate: Int, channels: Int, requester: Any) =
            try {
                open(
                    app,
                    supervisor,
                    reopen,
                    StreamFormat(sampleRate = dsdBitRate / 8, channels = channels, sourceBits = 1, dsdBitRate = dsdBitRate),
                    requester,
                )
            } catch (error: BitPerfectTransportException) {
                if (!error.retrySame) {
                    BitPerfectOutput.noteRawDsdFailed()
                    if (error.awaitsHandback) {
                        throw BitPerfectTransportException(
                            error.message.orEmpty(), error, error.kind, awaitsHandback = false,
                        )
                    }
                }
                throw error
            }

        override fun noteRawDsdFailed() = BitPerfectOutput.noteRawDsdFailed()

        override fun newStream() {
            forgetExpiredDacReturn()
            reopen.reset(detachGeneration)
            supervisor.newStream()
        }

        override fun recover(transport: BitPerfectTransport, reason: TransportFailure, requester: Any) =
            BitPerfectOutput.recover(supervisor, reopen, transport, reason, requester)

        override fun release(requester: Any) = BitPerfectOutput.release(requester)

        override fun publish(status: BitPerfectOutput.Status, requester: Any) =
            publishScoped(status, requester, playerToken)

        override fun publishIdle(requester: Any) = clearScoped(requester, playerToken)

        override fun isPolicyCurrent(transport: BitPerfectTransport) =
            BitPerfectOutput.policyChange(transport) == null

        override fun policyChange(transport: BitPerfectTransport) =
            BitPerfectOutput.policyChange(transport)

        override fun reportAndroidMixerFallback(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) {
            reportForPlayer(app, StreamFormat(sampleRate, channels, sourceBits), playerToken)
        }

        override fun normalOutputPending(): Boolean {
            // Normal output cannot start while the DAC is still claimed.
            closeParked("Android's normal output takes over")
            val pending = normalOutputPending(app)
            // If Direct USB just handed the DAC back, soften Android's visible slider once
            // (lower-only) before audio resumes so volume cannot jump above Direct USB's level.
            if (!pending) {
                applyDirectHandbackCapIfDue(app)
            }
            return pending
        }

        override fun reopenPending(): Boolean {
            reopen.syncDetach(detachGeneration)
            // Until the DAC is back there is nothing to open, and nothing may play elsewhere.
            if (dacReturnWaiting()) return true
            // It has settled: Android taking the DAC back is not waited for.
            if (dacReturn.open) return false
            return if (android.os.SystemClock.elapsedRealtime() < reopen.androidPollAtMs) {
                true
            } else if (supervisor.retrying || reopen.policyReopenDirect) {
                android.os.SystemClock.elapsedRealtime() < reopen.directRetryAtMs
            } else {
                normalOutputPending()
            }
        }

        override fun failoverLimitMs(): Long =
            if (dacReturn.open || (effectiveMode == BitPerfectMode.USB_DIRECT && usbDirectAttached())) {
                UsbRetryPolicy.BUDGET_MS
            } else {
                BitPerfectAudioSink.FAILOVER_LIMIT_MS
            }

        override fun onPlayedSteadily(transport: BitPerfectTransport) = supervisor.notePlayedSteadily()

        override fun onFailoverTimeout(sampleRate: Int, channels: Int, sourceBits: Int, requester: Any) {
            supervisor.giveUpRetrying()
            giveUpDacReturn()
            BitPerfectOutput.onFailoverTimeout(
                app, reopen, StreamFormat(sampleRate, channels, sourceBits),
            )
        }

        override fun softwareLevel(transport: BitPerfectTransport) = sinkLevel(transport)

        override fun softwareGain(transport: BitPerfectTransport) = sinkGain(transport)

        override fun reductionGain(transport: BitPerfectTransport) = 1f

        override fun normalReductionGain() = 1f

        override fun leadInMs(transport: BitPerfectTransport) =
            BitPerfectOutput.leadInMs(transport)

        override fun leadInPlayed(transport: BitPerfectTransport) =
            BitPerfectOutput.leadInPlayed(transport)

        override fun onTransportAdvancing(transport: BitPerfectTransport) =
            BitPerfectOutput.onTransportAdvancing(app, transport)

        override fun forgetLeadIn() = BitPerfectOutput.forgetLeadIn()

        override fun noteNormalOutputStopped() {
            normalStoppedAtMs = android.os.SystemClock.elapsedRealtime()
        }

        override fun park(requester: Any, resting: Boolean) = BitPerfectOutput.park(requester, resting)

        override fun discardParked(requester: Any) = BitPerfectOutput.discardParked(requester)

        override fun audioTakenByAnotherApp() = focus.taken || isAnotherAppPlayingMedia(app)

        override fun briefFocusHoldMs() = focus.briefHoldMs

        override fun pausedByListener() = focus.stopped || focus.taken

        override fun retriesDirectUsb() = supervisor.retrying || reopen.policyReopenDirect || dacReturn.open

        override fun releaseGuards(generation: Long) {
            UsbdacWakeLock.release(generation)
            UsbdacSilentKeepAlive.release(generation)
        }

        override fun noteDataWait(waitedMs: Long, resumed: Boolean) {
            com.music.bitchord.data.AppDiagnostics.recordUsb(
                "no audio data for ${waitedMs / 1_000} s, ${if (resumed) "then playing again" else "then treated as a pause"}: " +
                    waitSurroundings(),
            )
        }

        override fun noteShortDataWait(waitedMs: Long, count: Int) {
            com.music.bitchord.data.AppDiagnostics.recordUsb(
                "audio data ran out for $waitedMs ms (count $count): ${waitSurroundings()}",
            )
        }

        private fun waitSurroundings(): String {
            val screenOn = app.getSystemService(android.os.PowerManager::class.java)?.isInteractive
            return "screen ${if (screenOn == false) "off" else "on"}, " +
                "network ${if (com.music.bitchord.playback.cache.AudioCache.isOffline()) "none" else "available"}"
        }

        override fun listenerActions() = focus.listenerActions
    }
}

/**
 * Detects another app playing media while ReChord is genuinely paused or at the end of its queue
 * (not in a mid-track network rebuffer) so the USB DAC is handed back quickly instead of being
 * held through the pause. Ignores [AudioManager.isMusicActive] while our own silent keep-alive
 * track is active or within its 500 ms post-pause settle window.
 */
internal fun BitPerfectOutput.isAnotherAppPlayingMedia(context: Context): Boolean {
    if (!focus.stopped) return false
    if (UsbdacSilentKeepAlive.isActiveOrRecentlyStopped()) return false
    val audio = context.getSystemService(AudioManager::class.java) ?: return false
    return runCatching { audio.isMusicActive }.getOrDefault(false)
}


internal fun BitPerfectOutput.settingsSnapshot() = SettingsSnapshot(
    mode = effectiveConfiguredMode(),
    wiredDriver = AppSettings.wiredHiResDriver.value,
    convert = AppSettings.convertForLimitedDac.value,
)

/** Forgets whatever a changed setting or re-attached device has made stale. */
internal fun BitPerfectOutput.syncRouteMemory(context: Context, audio: AudioManager?): RouteMemory.UsbSettings {
    synchronized(this) {
        val settings = settingsSnapshot()
        if (routedSettings != settings) {
            if (routedSettings != null) {
                routeMemory.clear()
                usbArrival.mixerOnly.clear()
                wiredMixerOnly.clear()
            }
            routedSettings = settings
            routeExhausted = false
            clearPlannedSkipsLocked()
        }
        val wiredId = audio?.let(ExclusiveTransport::wiredHiResDevice)?.id
        if (routedWiredId != wiredId) {
            // A replugged jack keeps its attachment key, so its history is dropped here.
            routeMemory.invalidate { it.attachment.startsWith(WIRED_ATTACHMENT) }
            wiredMixerOnly.clear()
            routedWiredId = wiredId
            routeExhausted = false
        }
        val manager = UsbDirectDevices.manager(context)
        val usb = manager?.let(UsbDirectDevices::audioDevice)
        val attachment = if (manager != null && usb != null) {
            RouteMemory.UsbAttachment(
                usb.deviceId, usb.deviceName, manager.hasPermission(usb), isFixedVolumeApproved(context, usb),
            )
        } else null
        // A DAC newly attached starts the window in which Android may not yet offer its outputs.
        // The first look only records what is already there.
        usbArrival.look(attachment?.deviceId, android.os.SystemClock.elapsedRealtime())
        val usbSettings = RouteMemory.UsbSettings(
            attachment,
            softwareVolume = usb?.let { wantsSoftwareVolume(context, it) } ?: AppSettings.usbSoftwareVolume.value,
        )
        val previous = lastUsbSettings
        lastUsbSettings = usbSettings
        if (routeMemory.updateUsb(usbSettings)) {
            routeExhausted = false
            clearPlannedSkipsLocked()
            // Clear the repeated-error hold only on an explicit user-level access change,
            // never on a bare deviceId re-enumeration (which preserves the rebuild-loop guard).
            val userAccessChange = previous != null && (
                (previous.attachment?.permitted != true && attachment?.permitted == true) ||
                    (previous.attachment?.fixedApproved != true && attachment?.fixedApproved == true) ||
                    previous.softwareVolume != usbSettings.softwareVolume
                )
            if (userAccessChange) systemOutputHold.clear()
        }
        return usbSettings
    }
}

internal fun RouteMemory.UsbAttachment.matches(device: UsbDevice): Boolean =
    deviceId == device.deviceId && deviceName == device.deviceName

/** Null while [transport] still matches the mode and settings it opened under; otherwise what changed. */
internal fun BitPerfectOutput.policyChange(transport: BitPerfectTransport): String? {
    if (active !== transport) return "output replaced"
    if (transport !is UsbdacDirectTransport) return null
    val policy = activeUsbPolicy ?: return "no policy recorded"
    val currentOptions = cachedUsbOptions
    return when {
        effectiveMode != BitPerfectMode.USB_DIRECT -> "mode now ${effectiveMode.name}, opened as USB_DIRECT"
        policy.revision != routeMemory.usbRevision ->
            "usb settings changed (${routeMemory.lastUsbChange.ifEmpty { "unknown" }})"
        policy.softwareVolume != AppSettings.usbSoftwareVolume.value ->
            "software volume ${policy.softwareVolume}->${AppSettings.usbSoftwareVolume.value}"
        policy.convert != AppSettings.convertForLimitedDac.value ->
            "convert ${policy.convert}->${AppSettings.convertForLimitedDac.value}"
        !policy.options.honours(currentOptions) ->
            "usb dac options changed (${policy.options.changes(currentOptions).joinToString(", ")})"
        else -> null
    }
}

/** Gathers the facts the planner needs; details only for the outputs the mode can use. */
internal fun BitPerfectOutput.routingInputs(context: Context, audio: AudioManager, format: StreamFormat): RoutingInputs {
    val usbSettings = syncRouteMemory(context, audio)
    val settings = settingsSnapshot()
    val mode = resolveEffectiveMode(context, audio)
    effectiveMode = mode
    val manager = UsbDirectDevices.manager(context)
    val usb = manager?.let(UsbDirectDevices::audioDevice)
    val usbDirect = if (manager != null && usb != null) {
        usbDirectSnapshot(context, usb, usbSettings, settings, format, mode == BitPerfectMode.USB_DIRECT)
    } else null
    val usbMode = mode == BitPerfectMode.USB_DIRECT || mode == BitPerfectMode.USB_ANDROID
    val androidUsbDevice = MixerTransport.usbDevice(audio)
    return RoutingInputs(
        settings = settings,
        device = DeviceSnapshot(
            sdkInt = Build.VERSION.SDK_INT,
            selectedOutputKind = selectedOutputKind(audio),
            newestKind = AudioRouting.newestKind,
            hasBluetooth = hasBluetoothOutput(audio),
            usbDirect = usbDirect,
            androidUsb = androidUsbDevice?.let { androidUsbSnapshot(audio, it, format, usbMode) },
            wired = ExclusiveTransport.wiredHiResDevice(audio)?.let {
                wiredSnapshot(context, it, settings, format, mode == BitPerfectMode.DAP_EXCLUSIVE)
            },
            isCarProjection = isCarProjection(context, audio),
            remoteSpeakerActive = AudioRouting.remoteSpeakerActive,
        ),
        format = format,
    )
}

internal fun BitPerfectOutput.usbDirectSnapshot(
    context: Context,
    device: UsbDevice,
    usbSettings: RouteMemory.UsbSettings,
    settings: SettingsSnapshot,
    format: StreamFormat,
    inUse: Boolean,
): UsbDirectSnapshot {
    val attachment = usbSettings.attachment?.takeIf { it.matches(device) }
    val base = UsbDirectSnapshot(device.deviceName, permitted = attachment?.permitted == true)
    if (!inUse || !base.permitted || !UsbdacNativeGuard.available) return base
    val dsdBitRate = format.dsdBitRate
    val caps = UsbdacSessionHost.cachedCapabilities(device.deviceId)
    val hardwareAvailable = mayUseHardwareVolume(context, device)
    if (dsdBitRate != null) {
        val options = resolveUsbOptions(context, device)
        val (known, resolved) = resolveDsdStateForDevice(context, device, dsdBitRate, format.channels, options)
        // Software volume is forbidden for DSD/DoP.
        val volMode = OutputRoutePlanner.volumeMode(
            hardwareAvailable = hardwareAvailable,
            softwareEnabled = false,
            fixedApproved = attachment?.fixedApproved == true,
        )
        // When capabilities were cleared (e.g. compatibility-mode switch), stay optimistic
        // so UsbdacDirectTransport.open() resolves DSD from the freshly opened session.
        val supported = rawDsdAllowedAfterPolicyChange(BitPerfectMode.USB_DIRECT, options.dsdMode, known, resolved) &&
            (known || UsbdacSessionHost.describe(device) != null)
        return base.copy(
            formatSupported = supported,
            volumeMode = volMode,
            convertedSupported = false,
            convertedVolumeMode = null,
        )
    }
    val options = resolveUsbOptions(context, device)
    val persistedPcm = loadPersistedPcmCapabilities(context, device, options.compatibilityMode)
    val allowUac3Legacy = !UsbdacSessionHost.isUac3LegacyRejected(
        device.deviceId,
        format.sampleRate,
        format.channels,
        format.sourceBits,
    )
    val exactState = when {
        caps != null -> UsbdacSessionHost.supportsExactPcmState(
            caps,
            format.sampleRate,
            format.channels,
            format.sourceBits,
            allowUac3LegacyFallback = allowUac3Legacy,
            confirmedPcm = persistedPcm?.confirmedPcm.orEmpty(),
        )
        persistedPcm != null -> UsbdacSessionHost.supportsExactPcmState(
            persistedPcm,
            format.sampleRate,
            format.channels,
            format.sourceBits,
            allowUac3LegacyFallback = allowUac3Legacy,
        ).let { state ->
            // Multi-configuration devices (e.g. UAC3 + legacy config 0) may expose different
            // formats per configuration, so never rule out exact Direct USB from a saved "no".
            if (state == ExactPcmSupport.UNSUPPORTED && device.configurationCount > 1) {
                ExactPcmSupport.UNCERTAIN
            } else {
                state
            }
        }
        UsbdacSessionHost.describe(device) != null -> ExactPcmSupport.UNCERTAIN
        else -> ExactPcmSupport.UNSUPPORTED
    }
    val exact = exactState != ExactPcmSupport.UNSUPPORTED
    val exactUncertain = exactState == ExactPcmSupport.UNCERTAIN
    val effectiveUacVersion = caps?.uacVersion ?: persistedPcm?.uacVersion
    val uac3LegacyUntried = effectiveUacVersion == dev.usbdac.UacVersion.V3 && allowUac3Legacy
    val persistedSupportsPcm = persistedPcm?.supportsPcm?.takeUnless { !it && device.configurationCount > 1 }
    val supportsPcm = caps?.supportsPcm ?: persistedSupportsPcm ?: (UsbdacSessionHost.describe(device) != null)
    val converted = settings.convert && (supportsPcm || uac3LegacyUntried)
    val volMode = OutputRoutePlanner.volumeMode(
        hardwareAvailable = hardwareAvailable,
        softwareEnabled = usbSettings.softwareVolume,
        fixedApproved = attachment?.fixedApproved == true,
    )
    return base.copy(
        formatSupported = exact,
        exactUncertain = exactUncertain,
        volumeMode = volMode,
        convertedSupported = converted,
        convertedVolumeMode = if (converted) volMode else null,
    )
}

internal fun BitPerfectOutput.androidUsbSnapshot(
    audio: AudioManager,
    device: android.media.AudioDeviceInfo,
    format: StreamFormat,
    inUse: Boolean,
): AndroidUsbSnapshot {
    val profile = DeviceProfiles.forUsbOutput(device.productName?.toString().orEmpty())
    val base = AndroidUsbSnapshot(ANDROID_USB_ATTACHMENT + device.id, profile = profile)
    if (!inUse) return base
    val mixer = if (Build.VERSION.SDK_INT >= 34) {
        val profiles = MixerTransport.bitPerfectProfiles(audio, device).orEmpty()
        listOf(false, true).map { convert ->
            MixerTransport.bestFormat(
                profiles, format.sampleRate, format.channels, format.sourceBits, convert,
            ) != null
        }
    } else {
        listOf(false, false)
    }
    val directRates = advertisedDirectRates(device.sampleRates, format.sampleRate)
    return base.copy(
        mixerExact = mixer[0],
        mixerConverted = mixer[1],
        directDepths = directDepths(
            directRates,
            format.channels,
            cached = null,
            allowFloat = base.profile.allowFloatDirectPcm,
        ),
        nativeDepths = nativeDepths(device),
    )
}

internal fun advertisedDirectRates(advertisedRates: IntArray, requestedRate: Int): List<Int> =
    if (advertisedRates.isEmpty() || requestedRate in advertisedRates) listOf(requestedRate) else emptyList()

internal fun BitPerfectOutput.wiredSnapshot(
    context: Context,
    device: android.media.AudioDeviceInfo,
    settings: SettingsSnapshot,
    format: StreamFormat,
    inUse: Boolean,
): WiredSnapshot {
    val key = wiredKey(device)
    val profile = DeviceProfiles.forWiredJack(
        productName = device.productName?.toString().orEmpty(),
        isPromotedBuiltInSink = !AudioRouting.isExplicitWiredType(device.type),
    )
    val base = WiredSnapshot(WIRED_ATTACHMENT + key, profile = profile)
    if (!inUse) return base
    val caps = wiredCapabilities?.takeIf { it.key == key }
        ?: loadWiredCapabilities(context, key)?.also { wiredCapabilities = it }
    // Capabilities are probed for stereo only.
    val cached = caps?.directRatesByDepth?.takeIf { format.channels == 2 }
    val rates = if (settings.convert) {
        val offered = cached?.keys?.takeIf { it.isNotEmpty() }?.toList()
            ?: device.sampleRates.takeIf { it.isNotEmpty() }?.toList()
            ?: BitPerfectPcm.STANDARD_RATES
        BitPerfectPcm.rankRates(format.sampleRate, offered + format.sampleRate).take(MAX_RATE_ATTEMPTS)
    } else {
        listOf(format.sampleRate)
    }
    return base.copy(
        aaudioExclusive = caps?.aaudioExclusiveSupported,
        directDepths = directDepths(rates, format.channels, cached, allowFloat = profile.allowFloatDirectPcm),
    )
}

/** The depths the output itself reports; empty when it reports none Direct PCM can use. */
internal fun BitPerfectOutput.nativeDepths(device: android.media.AudioDeviceInfo): Set<Int> {
    if (Build.VERSION.SDK_INT < 31) return emptySet()
    return device.encodings.map(MixerTransport::bits).filterTo(LinkedHashSet()) { it > 0 }
}

/** What Android offered for the USB output, for the log; numbers only. */
internal fun BitPerfectOutput.androidUsbDetail(
    context: Context,
    audio: AudioManager,
    format: StreamFormat,
    transport: BitPerfectTransport,
): String {
    val device = MixerTransport.usbDevice(audio)
    val usb = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
    val mixer = if (device != null && Build.VERSION.SDK_INT >= 34) {
        MixerTransport.bitPerfectProfiles(audio, device)
            ?.map { "${it.format.sampleRate}/${MixerTransport.bits(it.format.encoding)}" }
    } else {
        null
    }
    val profiles = if (device != null && Build.VERSION.SDK_INT >= 31) {
        device.audioProfiles.map { profile ->
            "${OutputDiagnostics.encodingName(profile.format)}@${profile.sampleRates.sorted().joinToString(",")}"
        }
    } else {
        emptyList()
    }
    // An empty list means Android lists no limit; otherwise Android resamples a rate that is not in it.
    val rates = device?.sampleRates?.toSet().orEmpty()
    val rateListed = when {
        device == null -> "unknown"
        rates.isEmpty() -> "any"
        transport.sampleRate in rates -> "yes"
        else -> "no"
    }
    return OutputDiagnostics.androidUsbDetail(
        usbIds = usb?.let { "${UsbdacTelemetry.hex4(it.vendorId)}:${UsbdacTelemetry.hex4(it.productId)}" },
        mixerStatus = device?.let { MixerTransport.mixerStatus(audio, it) } ?: "no usb output",
        mixer = mixer,
        encodings = device?.encodings?.map(OutputDiagnostics::encodingName).orEmpty(),
        profiles = profiles,
        directDepths = directDepths(
            device?.sampleRates?.let { advertisedDirectRates(it, format.sampleRate) } ?: listOf(format.sampleRate),
            format.channels,
            cached = null,
            allowFloat = DeviceProfiles.forUsbOutput(
                device?.productName?.toString().orEmpty(),
            ).allowFloatDirectPcm,
        )[format.sampleRate].orEmpty(),
        opened = transport.outputBits.takeIf { transport.driver == BitPerfectDriver.DIRECT_PCM },
        rateListed = rateListed,
        volume = "${audio.getStreamVolume(AudioManager.STREAM_MUSIC)}/${audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}",
        guardEngaged = false,
    )
}

/** What Direct PCM offers at each of [rates]; a probed capability is trusted over a new query. */
internal fun BitPerfectOutput.directDepths(
    rates: List<Int>,
    channels: Int,
    cached: Map<Int, Set<Int>>?,
    allowFloat: Boolean = true,
): Map<Int, Set<Int>> {
    if (Build.VERSION.SDK_INT < 29) return emptyMap()
    return rates.associateWith { rate ->
        DirectAudioTrackTransport.candidateDepths(allowFloat = allowFloat).filterTo(LinkedHashSet()) { bits ->
            cached?.get(rate)?.contains(bits) == true ||
                DirectAudioTrackTransport.supports(rate, channels, bits, allowFloat = allowFloat)
        }
    }
}

internal fun BitPerfectOutput.plan(context: Context, inputs: RoutingInputs): RoutePlan {
    val memory = dacMemory(context)
    val audio = context.getSystemService(AudioManager::class.java)
    val ids = HashMap<String, DacId?>()
    fun planWith(ignoreTransient: Boolean) = OutputRoutePlanner.plan(inputs) { candidate ->
        routeMemory.blocked(candidate, ignoreTransient) ?: if (!shouldPersistFailure(candidate)) {
            // USB Direct and USB Direct PCM failures stay in-process only so route-settle
            // hiccups, setting changes, or replugs never poison a USB DAC on disk.
            null
        } else {
            ids.getOrPut(candidate.attachment) {
                dacId(context, audio, candidate.attachment)
            }?.let { memory.failure(it, candidate) }
        }
    }.copy(ignoredTransient = ignoreTransient)
    var plan = planWith(false)
    // Every output is held back only for a while: the best one gets its try on each stream
    // before normal output is chosen.
    if (plan.candidates.isEmpty() && plan.mode != BitPerfectMode.OFF &&
        plan.skipped.any { it.reason == SkipReason.FAILED || it.reason == SkipReason.STALLED }
    ) {
        val retry = planWith(true)
        if (retry.candidates.isNotEmpty()) plan = retry
    }
    // While the DAC is between drivers, or Android has not offered its outputs yet, absence proves nothing.
    lastPlannedChannels = inputs.format.channels
    lastPlannedMode = plan.mode
    lastPlannedAndroidUsbId = if (plan.mode == BitPerfectMode.USB_ANDROID && Build.VERSION.SDK_INT >= 34) {
        audio?.let(MixerTransport::usbDevice)?.id
    } else {
        null
    }
    lastDirectPlanSkips = filterPlanSkipsForBlockReason(
        mode = plan.mode,
        plan = plan,
        androidMixerConverted = inputs.device.androidUsb?.mixerConverted == true,
    )
    val warming = androidWarming(context, plan)
    if (!normalOutputPending(context) && !warming) {
        recordAndroidSupportFact(context, audio, plan)
        routeExhausted = OutputRoutePlanner.exhausted(plan, inputs.format.channels, routeExhausted)
        recomputeReady()
    } else {
        recomputeBlockReasonLocked()
    }
    return plan
}

/** Asks for the one thing only the listener can grant, when it is what blocks Direct USB. */
internal fun BitPerfectOutput.offerBlockedApproval(context: Context, plan: RoutePlan) {
    if (plan.skipped.none { it.reason == SkipReason.VOLUME_APPROVAL_NEEDED }) return
    val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
    requestFixedVolumeApproval(context, device)
}

/** Triggers a debounced USB permission request when Direct USB is skipped for missing permission. */
internal fun BitPerfectOutput.offerBlockedPermission(context: Context, plan: RoutePlan) {
    if (plan.skipped.none { it.driver == BitPerfectDriver.USB_DIRECT && it.reason == SkipReason.PERMISSION_NEEDED }) {
        return
    }
    UsbDirectDevices.schedulePermissionRequest(context)
}


/** Clears a temporary Direct USB hold and immediately triggers a single player rebuild. */
internal fun BitPerfectOutput.retryDirectUsbImpl(context: Context) {
    synchronized(this) {
        appContextForApprovals = context.applicationContext
        systemOutputHold.clear()
        holdExpiryTask?.cancel(false)
        holdExpiryTask = null
        autoReclaimedHoldDeviceId = null
        rawDsdSuppressedUntilMs = 0L
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        routeExhausted = false
        lastDirectPlanSkips = emptyList()
        recomputeBlockReasonLocked()
    }
    onRebuildRequested?.invoke()
}

/** Enables DAC sample-rate matching for limited-clock DACs (e.g. 48 kHz-only dongles). */
internal fun BitPerfectOutput.enableFormatMatchingImpl(context: Context) {
    synchronized(this) {
        appContextForApprovals = context.applicationContext
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        routeExhausted = false
        lastDirectPlanSkips = emptyList()
        recomputeBlockReasonLocked()
    }
    // OutputTriggers.observe() collects convertForLimitedDac and requests the single rebuild.
    AppSettings.setConvertForLimitedDac(true)
}

/**
 * Whether an attached Direct USB DAC can accept raw DSD ([dsdBitRate], [channels])
 * directly without PCM decimation. Side-effect-free: inspects only cached
 * capabilities from an open/seen [DacSession] (or opens nothing), so a track
 * never stalls when no DSD-capable DAC is active.
 */
/** Brief cooldown after a raw-DSD failure so re-prepare switches to 176.4 kHz PCM cleanly. */
