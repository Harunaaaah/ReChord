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


internal fun BitPerfectOutput.captureLiveFeedbackTraceImpl(): String? {
    val transport = synchronized(this) { (active as? UsbdacDirectTransport) ?: parked } ?: return null
    return transport.captureFeedbackTraceJson()
}

internal fun BitPerfectOutput.attachedDirectDac(context: Context): DacId? =
    UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)?.let(::usbDacId)

internal fun BitPerfectOutput.resolveUsbOptions(context: Context, device: UsbDevice? = null): UsbdacSessionOptions {
    val resolvedDevice = device ?: UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
    val id = resolvedDevice?.let(::usbDacId)
    val memory = dacMemory(context)
    val configuredCompatibility = id?.let { memory.compatibilityMode(it, AppSettings.usbCompatibilityMode.value) }
        ?: AppSettings.usbCompatibilityMode.value
    val learnedExtended = configuredCompatibility == UsbCompatibilityMode.STANDARD &&
        resolvedDevice != null &&
        resolvedDevice.deviceId in autoExtendedDeviceIds &&
        (id == null || !memory.hasSavedCompatibilityMode(id))
    val compatibilityMode = if (learnedExtended) UsbCompatibilityMode.EXTENDED else configuredCompatibility
    val softwareVolumeChosen = id?.let(memory::softwareVolume) == true
    val rememberedVolume = resolvedDevice?.let { hardwareVolumeFacts(context).known(deviceKey(it)) }
    return UsbdacSessionOptions(
        dsdMode = id?.let { memory.dsdMode(it, AppSettings.usbDsdMode.value) } ?: AppSettings.usbDsdMode.value,
        compatibilityMode = compatibilityMode,
        strictClockVerification = id?.let { memory.strictClockVerification(it, AppSettings.usbStrictClockVerification.value) }
            ?: AppSettings.usbStrictClockVerification.value,
        bufferProfile = id?.let { memory.bufferProfile(it, AppSettings.usbBufferProfile.value) }
            ?: AppSettings.usbBufferProfile.value,
        preserveFixedStartupVolume = rememberedVolume == HardwareVolume.MISSING,
        leaveVolumeAlone = rememberedVolume == HardwareVolume.UNUSABLE || softwareVolumeChosen,
        softwareVolumeChosen = softwareVolumeChosen,
        quirkOverrides = resolvedDevice?.let { UsbdacSessionHost.quirkOverridesFor(it, compatibilityMode) }.orEmpty(),
        captureFeedbackTrace = true,
        compatibilityLearned = learnedExtended,
    )
}

internal fun BitPerfectOutput.refreshUsbOptions(context: Context) {
    val resolved = resolveUsbOptions(context)
    cachedUsbOptions = resolved
    _usbDsdModeChoice.value = resolved.dsdMode
    _usbCompatibilityChoice.value = resolved.compatibilityMode
    _usbStrictClockChoice.value = resolved.strictClockVerification
    _usbBufferProfileChoice.value = resolved.bufferProfile
    _usbSoftwareVolumeChoice.value = resolved.softwareVolumeChosen
}

internal fun BitPerfectOutput.chooseUsbDsdModeImpl(context: Context, mode: UsbDsdMode) {
    synchronized(this) {
        val dac = attachedDirectDac(context)
        if (dac != null) dacMemory(context).saveDsdMode(dac, mode) else AppSettings.setUsbDsdMode(mode)
        rawDsdSuppressedUntilMs = 0L
        _usbDsdModeChoice.value = mode
        cachedUsbOptions = resolveUsbOptions(context)
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        closeParkedAsync(detachParkedLocked("a setting of the DAC changed"))
        UsbDirectDevices.onChanged?.invoke()
    }
}

internal fun BitPerfectOutput.clearAttachedUsbCapabilityCacheLocked(context: Context) {
    capabilityResetGen++
    val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
    UsbdacSessionHost.forgetCapabilities(device.deviceId)
    val devKey = deviceKey(device)
    DacCapabilityStore.capabilityPrefs(context)
        .edit()
        .remove("$USB_DSD_CAP_PREFIX$devKey")
        .remove("$USB_PCM_CAP_PREFIX$devKey")
        .apply()
}

internal fun BitPerfectOutput.chooseUsbCompatibilityModeImpl(context: Context, mode: UsbCompatibilityMode) {
    synchronized(this) {
        val attached = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
        val wasAutoExtended = attached?.deviceId?.let { devId ->
            standardFailureCountsByDeviceId.remove(devId)
            autoExtendedDeviceIds.remove(devId)
        } == true
        val changed = mode != _usbCompatibilityChoice.value || wasAutoExtended
        val dac = attached?.let(::usbDacId)
        if (dac != null) dacMemory(context).saveCompatibilityMode(dac, mode) else AppSettings.setUsbCompatibilityMode(mode)
        rawDsdSuppressedUntilMs = 0L
        _usbCompatibilityChoice.value = mode
        cachedUsbOptions = resolveUsbOptions(context)
        if (changed) clearAttachedUsbCapabilityCacheLocked(context)
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        closeParkedAsync(detachParkedLocked("a setting of the DAC changed"))
        UsbDirectDevices.onChanged?.invoke()
    }
}

internal fun BitPerfectOutput.chooseUsbStrictClockVerificationImpl(context: Context, strict: Boolean) {
    synchronized(this) {
        val dac = attachedDirectDac(context)
        if (dac != null) dacMemory(context).saveStrictClockVerification(dac, strict) else AppSettings.setUsbStrictClockVerification(strict)
        rawDsdSuppressedUntilMs = 0L
        _usbStrictClockChoice.value = strict
        cachedUsbOptions = resolveUsbOptions(context)
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        closeParkedAsync(detachParkedLocked("a setting of the DAC changed"))
        UsbDirectDevices.onChanged?.invoke()
    }
}

internal fun BitPerfectOutput.chooseUsbBufferProfileImpl(context: Context, profile: UsbBufferProfile) {
    synchronized(this) {
        val dac = attachedDirectDac(context)
        if (dac != null) dacMemory(context).saveBufferProfile(dac, profile) else AppSettings.setUsbBufferProfile(profile)
        rawDsdSuppressedUntilMs = 0L
        _usbBufferProfileChoice.value = profile
        cachedUsbOptions = resolveUsbOptions(context)
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        closeParkedAsync(detachParkedLocked("a setting of the DAC changed"))
        UsbDirectDevices.onChanged?.invoke()
    }
}

/** The app's volume instead of the attached DAC's own, for a DAC that ignores its own. */
internal fun BitPerfectOutput.chooseUsbSoftwareVolumeImpl(context: Context, enabled: Boolean) {
    synchronized(this) {
        val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
        if (enabled && !choseSoftwareVolume(context, device)) startSoftwareVolumeNoLouder(context, device)
        dacMemory(context).saveSoftwareVolume(usbDacId(device), enabled)
        rawDsdSuppressedUntilMs = 0L
        _usbSoftwareVolumeChoice.value = enabled
        cachedUsbOptions = resolveUsbOptions(context)
        refreshFixedVolumeDevice(context, device)
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        closeParkedAsync(detachParkedLocked("a setting of the DAC changed"))
        UsbDirectDevices.onChanged?.invoke()
    }
}

/** Software volume takes over from the DAC's own control without getting louder than that is. */
internal fun BitPerfectOutput.startSoftwareVolumeNoLouder(context: Context, device: UsbDevice) {
    val id = usbDacId(device)
    val memory = dacMemory(context)
    val live = ((active as? UsbdacDirectTransport) ?: parked)
        ?.takeIf { it.usbDeviceId == device.deviceId }
        ?.volume?.takeIf { it.available }
    val attenuationDb = live
        // Muted is silent, whatever its level says.
        ?.let { if ((it.hasMute && it.muted) || DacVolume.muted.value) DacVolume.FLOOR_DB else it.currentDb - it.maxDb }
        // Not open now: the longest travel a DAC's control can have, so this is never too loud.
        ?: memory.volume(id, VolumeKind.DIRECT_HARDWARE)?.let { (1.0 - it) * DacVolume.FLOOR_DB }
        ?: return
    val saved = memory.volume(id, VolumeKind.DIRECT_SOFTWARE)
    val start = DacMemory.softwareStart(saved, attenuationDb)
    if (start < DacMemory.startLevel(saved)) memory.saveVolume(id, VolumeKind.DIRECT_SOFTWARE, start)
}

internal fun BitPerfectOutput.refreshRateSwitching(context: Context) {
    _reconnectOnRateChange.value =
        attachedDirectDac(context)?.let(dacMemory(context)::reconnectsOnRateChange)
}

/** Playback is left alone; the choice applies at the next change of format. */
internal fun BitPerfectOutput.chooseRateSwitchingImpl(context: Context, reconnect: Boolean) {
    synchronized(this) {
        val id = attachedDirectDac(context) ?: return
        dacMemory(context).saveReconnectOnRateChange(id, reconnect)
        _reconnectOnRateChange.value = reconnect
        // What failed under the other choice may work under this one. The open
        // stream's policy is untouched, so playback carries on.
        routeMemory.invalidate { it.driver == BitPerfectDriver.USB_DIRECT }
        if (reconnect) closeParkedAsync(detachParkedLocked("a setting of the DAC changed"))
    }
}

internal fun BitPerfectOutput.park(requester: Any, resting: Boolean): Boolean {
    synchronized(this) {
        if (owner !== requester || (resting && appClosed)) return false
        val transport = active as? UsbdacDirectTransport ?: return false
        val context = appContextForApprovals ?: return false
        val dac = attachedDirectDac(context) ?: return false
        if (policyChange(transport) != null) return false
        // Reconnecting is for a change of format; a pause keeps the DAC either way.
        if (!resting && dacMemory(context).reconnectsOnRateChange(dac)) return false
        if (!transport.park()) return false
        val expiry = parkTimer.schedule(
            { restParked(transport) }, if (resting) 0L else PARK_MS, TimeUnit.MILLISECONDS,
        )
        parkedStream = BitPerfectOutput.Parked(transport, requester, activeUsbPolicy, expiry).also { it.resting = resting }
        leasedStatus = null
        owner = null
        active = null
        // The volume control stays on the parked DAC, so a change made now is kept.
        activeUsbPolicy = null
        noteHeldLocked()
        return true
    }
}

/**
 * No new stream came for the parked DAC: it stays claimed, but the phone may sleep and has its
 * volume keys back. What ends this is another app's music, an unplug, a changed setting, the
 * player going, or ReChord being closed.
 */
internal fun BitPerfectOutput.restParked(transport: UsbdacDirectTransport) {
    if (appClosed) {
        closeParked("ReChord was closed") { it.transport === transport }
        return
    }
    synchronized(this) {
        val held = parkedStream?.takeIf { it.transport === transport } ?: return
        held.resting = true
        transport.rest()
        if (volumeTarget?.transport === transport) volumeTarget = null
        leadHeard = null
        volumeState.leave(VolumeKind.DIRECT_HARDWARE, VolumeKind.DIRECT_SOFTWARE)
        publishVolume(null)
        DacVolume.onSoftwareLevel(null)
        publishIdle()
        holdWatch.start()
    }
    com.music.bitchord.data.AppDiagnostics.recordPlayback("DAC held through the pause")
}

internal fun BitPerfectOutput.discardParked(requester: Any) {
    // Its player is going: another may take over the wait for a dropped DAC.
    synchronized(this) { if (dacReturnFor === requester) dacReturnFor = null }
    closeParked("its player is gone") { it.requester === requester }
}

/** Detaches a parked DAC under this monitor without running blocking USB close I/O. [why] is for the log. */
internal fun BitPerfectOutput.detachParkedLocked(why: String, predicate: (BitPerfectOutput.Parked) -> Boolean = { true }): BitPerfectOutput.Parked? {
    val held = parkedStream ?: return null
    if (!predicate(held)) return null
    parkedStream = null
    held.expiry.cancel(false)
    closingParkedStreams.addLast(held)
    com.music.bitchord.data.AppDiagnostics.recordPlayback("DAC let go: $why")
    if (volumeTarget?.transport === held.transport) volumeTarget = null
    leadHeard = null
    letGoOfUsb(held.transport)
    publishIdle()
    noteHeldLocked()
    return held
}

/** Closes [held] while caller already holds [openLock] and refreshes handback on completion. */
internal fun BitPerfectOutput.closeDetachedParkedLocked(held: BitPerfectOutput.Parked) {
    runCatching { held.transport.close() }.onFailure { Log.w(TAG, "Could not close the parked DAC", it) }
    synchronized(this) {
        if (active !is UsbdacDirectTransport && parked == null) {
            if (usbDirectAttached()) handback.start() else handback.clear()
        }
    }
}

/** Drains any async parked closes before opening a candidate under [openLock] so opens never overtake them. */
internal fun BitPerfectOutput.finishClosingParkedUnderOpenLock() {
    while (true) {
        val next = synchronized(this) { closingParkedStreams.removeFirstOrNull() } ?: return
        closeDetachedParkedLocked(next)
    }
}

/** Closes a detached parked DAC under [openLock] (never on the main thread) if not already drained. */
internal fun BitPerfectOutput.closeDetachedParked(held: BitPerfectOutput.Parked) {
    synchronized(openLock) {
        val owned = synchronized(this) { closingParkedStreams.remove(held) }
        if (!owned) return
        closeDetachedParkedLocked(held)
    }
}

internal fun BitPerfectOutput.closeParkedAsync(held: BitPerfectOutput.Parked?) {
    if (held != null) parkTimer.execute { closeDetachedParked(held) }
}

/** Gives a parked DAC back to Android, serialized under [openLock] against concurrent opens/retunes. */
internal fun BitPerfectOutput.closeParked(why: String, predicate: (BitPerfectOutput.Parked) -> Boolean = { true }) {
    if (parkedStream == null) return
    synchronized(openLock) {
        val held = synchronized(this) { detachParkedLocked(why, predicate) } ?: return
        closeDetachedParked(held)
    }
}

/** Whether Direct USB would still open the parked DAC the way it was opened. */
internal fun BitPerfectOutput.isParkedPolicyCurrent(held: BitPerfectOutput.Parked): Boolean {
    val policy = held.policy ?: return false
    val currentOptions = appContextForApprovals?.let { resolveUsbOptions(it) } ?: policy.options
    return effectiveMode == BitPerfectMode.USB_DIRECT && policy.revision == routeMemory.usbRevision &&
        policy.softwareVolume == AppSettings.usbSoftwareVolume.value &&
        policy.convert == AppSettings.convertForLimitedDac.value &&
        policy.options.honours(currentOptions)
}

/** Starts the handback once Direct USB has closed. */
internal fun BitPerfectOutput.letGoOfUsb(released: UsbdacDirectTransport? = null) {
    val attached = appContextForApprovals
        ?.let(UsbDirectDevices::manager)
        ?.let(UsbDirectDevices::audioDevice)
    val usbStillAttached = attached != null
    if (usbStillAttached) handback.start() else handback.clear()
    volumeState.leave(VolumeKind.DIRECT_HARDWARE, VolumeKind.DIRECT_SOFTWARE)
    androidMixerSessionLevel = null
    if (!usbStillAttached) {
        directHandbackCap.clear()
    } else if (released != null && attached.deviceId == released.usbDeviceId) {
        directHandbackCap.arm(released.usbDeviceId, directHandbackLevel(released))
    } else {
        // Preserve any cap armed by an earlier Direct USB close (e.g. aborted reopen).
        directHandbackCap.preserveIfAttached(attached.deviceId)
    }
    publishVolume(null)
    DacVolume.onSoftwareLevel(null)
}

/** Moves the parked DAC to [format]; null with none parked. A failure closes it for a fresh claim. */
internal fun BitPerfectOutput.retuneParked(
    context: Context,
    format: StreamFormat,
    reopen: BitPerfectOutput.ReopenState,
    convert: Boolean,
    requestedDsdMode: DsdTransportMode = DsdTransportMode.NONE,
): Pair<BitPerfectTransport, DacId?>? {
    val capGen = capabilityResetGen
    val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
    // A DAC set to reconnect between formats was held only through the pause.
    val reconnects = device != null && dacMemory(context).reconnectsOnRateChange(usbDacId(device))
    synchronized(this) {
        detachParkedLocked("it is set to reconnect for a new format") { it.resting && reconnects && it.transport.sampleRate != format.sampleRate }
    }
    finishClosingParkedUnderOpenLock()
    val (held, policyOk) = synchronized(this) {
        val h = parkedStream ?: return null
        parkedStream = null
        h.expiry.cancel(false)
        holdWatch.stop()
        h to isParkedPolicyCurrent(h)
    }
    val retuned = runCatching {
        check(policyOk) { "USB settings changed" }
        check(device != null && device.deviceId == held.transport.usbDeviceId) { "Another DAC" }
        val id = usbDacId(device)
        val memory = dacMemory(context)
        val compat = resolveUsbOptions(context, device).compatibilityMode
        val preferredDepth = if (!convert && format.dsdBitRate == null) {
            loadPersistedPcmCapabilities(context, device, compat)
                ?.preferredWireDepth(format.sampleRate, format.sourceBits)
        } else {
            null
        }
        held.transport.retune(
            rate = format.sampleRate,
            channels = format.channels,
            sourceBits = format.sourceBits,
            convert = convert,
            dsdBitRate = format.dsdBitRate,
            requestedDsdMode = requestedDsdMode,
            preferredDepth = preferredDepth,
            savedLevel = { kind -> memory.volume(id, kind) },
        )
    }.getOrElse { error ->
        Log.w(TAG, "Could not retune; claiming the DAC again", error)
        val nativeDetail = OutputDiagnostics.nativeDetail(error)
        com.music.bitchord.data.AppDiagnostics.recordUsb(
            (if (held.resting) "held DAC lost, claimed afresh: " else "USB retune failed: ") +
                OutputDiagnostics.sanitize(error.message.orEmpty(), 120) +
                (nativeDetail?.let { ", detail=$it" } ?: ""),
        )
        synchronized(this) {
            if (volumeTarget?.transport === held.transport) volumeTarget = null
            leadHeard = null
            letGoOfUsb(held.transport)
            publishIdle()
            noteHeldLocked()
        }
        closeDetachedParkedLocked(held)
        val canTryUac3Fallback = requestedDsdMode == DsdTransportMode.NONE &&
            held.transport.capabilities.uacVersion == dev.usbdac.UacVersion.V3 &&
            device != null &&
            !UsbdacSessionHost.isUac3LegacyRejected(device.deviceId, format.sampleRate, format.channels, format.sourceBits)
        if (!canTryUac3Fallback &&
            OutputDiagnostics.splitNative(error.message).first == UsbdacDirectTransport.RATE_NOT_OFFERED
        ) {
            // The DAC said it lacks the rate: no retry, the ladder moves on once Android has it back.
            throw BitPerfectTransportException(
                "format", error, FailureKind.FORMAT_REJECTED, awaitsHandback = device != null,
            )
        }
        // The fresh claim is the retry: it waits a short settle, not Android taking the DAC back.
        if (device != null) {
            reopen.directRetryAtMs = android.os.SystemClock.elapsedRealtime() + UsbHandback.FAILED_CLAIM_SETTLE_MS
        }
        throw BitPerfectTransportException(
            UsbdacDirectTransport.RETUNE_FAILED, error, awaitsHandback = true, retrySame = true,
        )
    }
    device?.let { dev ->
        val compat = resolveUsbOptions(context, dev).compatibilityMode
        persistUsbCapabilities(
            context = context,
            device = dev,
            capabilities = retuned.capabilities,
            // A change of format proves a control, never that there is none.
            noteVolume = { dac -> if (retuned.volume != null && !retuned.keptStartupVolume) noteUsable(dac) },
            compatibilityMode = compat,
            expectedResetGen = capGen,
        )
    }
    com.music.bitchord.data.AppDiagnostics.updateUsbOpen("path=retune usb=${retuned.usbIds} ${retuned.setupLabel}")
    return retuned to device?.let(::usbDacId)
}


internal fun BitPerfectOutput.applySavedDriver(context: Context, audio: AudioManager?) {
    // A DAC that is waited for has not been unplugged.
    if (dacReturn.open) return
    val id = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)?.let(::usbDacId)
    if (id == null && audio != null && MixerTransport.usbDevice(audio) != null) {
        // Android still lists the USB DAC (e.g. brief USB reset or re-enumeration):
        // do not treat a transient UsbManager absence as an unplug and revert the mode.
        return
    }
    val name = id?.read?.first()
    if (name == driverDac) return
    driverDac = name
    val memory = dacMemory(context)
    val current = AppSettings.usbBitPerfectDriver.value
    val saved = id?.let(memory::driver)
    if (id != null && saved != null) memory.noteDirect(id, saved == BitPerfectMode.USB_DIRECT)
    if (saved != null && memory.defaultDriver == null) memory.defaultDriver = current
    val wanted = saved ?: memory.defaultDriver ?: return
    if (wanted != current) AppSettings.setUsbBitPerfectDriver(wanted)
}

/** The listener chose a USB driver: it belongs to the connected DAC, or is the default. */
internal fun BitPerfectOutput.chooseUsbDriverImpl(context: Context, driver: BitPerfectMode) {
    synchronized(this) {
        val memory = dacMemory(context)
        val id = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)?.let(::usbDacId)
        if (id == null) {
            memory.defaultDriver = driver
        } else {
            if (memory.defaultDriver == null) memory.defaultDriver = AppSettings.usbBitPerfectDriver.value
            memory.saveDriver(id, driver)
        }
        AppSettings.setUsbBitPerfectDriver(driver)
        UsbDirectDevices.syncAttachPrompt(context)
    }
}

/** Whether some DAC is saved with Direct USB, though the mode is another one while it is unplugged. */
internal fun BitPerfectOutput.knowsDirectDacImpl(context: Context): Boolean = dacMemory(context).knowsDirectDac

/** Forgets every DAC. A connected one goes to the starting level at once. */
internal fun BitPerfectOutput.resetSavedDacSettingsImpl(context: Context) {
    var clearedParked: BitPerfectOutput.Parked? = null
    synchronized(this) {
        clearedParked = detachParkedLocked("its saved settings were cleared")
        val memory = dacMemory(context)
        val defaultDriver = memory.defaultDriver
        memory.clear()
        defaultDriver?.let(AppSettings::setUsbBitPerfectDriver)
        val prefs = DacCapabilityStore.capabilityPrefs(context)
        val staleKeys = prefs.all.keys.filter {
            it.startsWith(LEGACY_VOLUME_PREFIX) ||
                it.startsWith(USB_DSD_CAP_PREFIX) ||
                it.startsWith(USB_PCM_CAP_PREFIX) ||
                it.startsWith(HardwareVolumeFacts.PREFIX)
        }
        prefs.edit().apply { staleKeys.forEach(::remove) }.apply()
        capabilityResetGen++
        routeMemory.clear()
        routeExhausted = false
        leadHeard = null
        clearPlannedSkipsLocked()
        lastDetachNotifiedDeviceId = null
        autoReclaimedHoldDeviceId = null
        clearUsbAndroidVolumeState()
        UsbdacSessionHost.clearCapabilities()
        AppSettings.setUsbDsdMode(UsbDsdMode.AUTO)
        AppSettings.setUsbCompatibilityMode(UsbCompatibilityMode.STANDARD)
        AppSettings.setUsbStrictClockVerification(false)
        AppSettings.setUsbBufferProfile(UsbBufferProfile.BALANCED)
        AppSettings.setBuiltInDacMode(BuiltInDacMode.AUTO)
        AudioRouting.clearBuiltInOutputSelection()
        invalidateWiredCapabilities(context)
        rawDsdSuppressedUntilMs = 0L
        refreshUsbOptions(context)
        recomputeReady()
    }
    closeParkedAsync(clearedParked)
    UsbDirectDevices.syncAttachPrompt(context)
    // Outside the lock: DacVolume calls back into this object while holding its own.
    val open = volumeTarget
    val resetLevel = if (open?.kind == VolumeKind.ANDROID_MEDIA) {
        val audio = context.getSystemService(AudioManager::class.java)
        val stream = currentAndroidStreamState(audio)
        resolveAndroidMixerInitialLevel(
            isVolumeFixed = audio?.isVolumeFixed == true,
            currentStreamVolume = stream?.first,
            maxStreamVolume = stream?.second,
            isStreamMuted = stream?.third == true,
            directHandbackCap = null,
            sessionLevel = null,
            sessionMatchesStream = false,
        )
    } else {
        DacMemory.START_CAP
    }
    if (DacVolume.level.value != null) DacVolume.set(resetLevel)
    // The starting level is not the listener's choice. Queued behind the
    // hardware request above, which saves once the DAC confirms it.
    open?.let { target ->
        volumeExecutor.execute { dacMemory(context).forgetVolume(target.dac, target.kind) }
    }
    refreshReady(context)
    UsbDirectDevices.onChanged?.invoke()
}

