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


internal fun BitPerfectOutput.isFixedVolumeApproved(context: Context, device: UsbDevice): Boolean =
    DacCapabilityStore.fixedVolumePrefs(context)
        .getBoolean(deviceKey(device), false)

internal fun BitPerfectOutput.refreshFixedVolumeDevice(context: Context, device: UsbDevice?) {
    if (device == null) {
        _fixedVolumeDevice.value = null
        _fixedVolumeApprovalRequest.value = null
        _usbHasHardwareVolume.value = false
        declinedDuringAttachment = null
        return
    }
    val key = deviceKey(device)
    val approved = isFixedVolumeApproved(context, device)
    val hardwareVolume = knownHardwareVolume(context, device)
    val info = BitPerfectOutput.FixedVolumeDevice(
        key,
        device.productName?.takeIf(String::isNotBlank) ?: "USB DAC",
        approved,
        volumeKnown = hardwareVolume != HardwareVolume.UNKNOWN,
    )
    _fixedVolumeDevice.value = info
    if (approved || _fixedVolumeApprovalRequest.value?.key != key) {
        _fixedVolumeApprovalRequest.value = null
    }
    // Only shown here. What is remembered is written after a real open, in one place.
    _usbHasHardwareVolume.value = hardwareVolume == HardwareVolume.USABLE &&
        !choseSoftwareVolume(context, device)
}

/** The listener turned software volume on for this DAC, although it has a control of its own. */
internal fun BitPerfectOutput.choseSoftwareVolume(context: Context, device: UsbDevice): Boolean =
    dacMemory(context).softwareVolume(usbDacId(device))

internal fun BitPerfectOutput.wantsSoftwareVolume(context: Context, device: UsbDevice): Boolean =
    AppSettings.usbSoftwareVolume.value || choseSoftwareVolume(context, device)

internal fun BitPerfectOutput.hardwareVolumeFacts(context: Context) = HardwareVolumeFacts(
    object : HardwareVolumeFacts.Store {
        private val prefs = DacCapabilityStore.capabilityPrefs(context)

        override fun flag(key: String) = if (prefs.contains(key)) prefs.getBoolean(key, false) else null
        override fun version(key: String) = if (prefs.contains(key)) prefs.getInt(key, 0) else null
        override fun putFlag(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
        override fun putVersion(key: String, value: Int) = prefs.edit().putInt(key, value).apply()
        override fun remove(key: String) = prefs.edit().remove(key).apply()
    },
    appVersion = BuildConfig.VERSION_CODE,
)

internal fun BitPerfectOutput.knownHardwareVolume(context: Context, device: UsbDevice): HardwareVolume =
    hardwareVolumeFacts(context).known(
        deviceKey(device),
        reported = UsbdacSessionHost.cachedCapabilities(device.deviceId)?.hasHardwareVolume,
    )

/**
 * Whether Direct USB may count on the DAC's own volume control. A DAC never opened before is
 * taken to have one: its first open finds out, and asks for approval without one.
 */
internal fun BitPerfectOutput.mayUseHardwareVolume(context: Context, device: UsbDevice): Boolean =
    !choseSoftwareVolume(context, device) && when (knownHardwareVolume(context, device)) {
        HardwareVolume.USABLE, HardwareVolume.UNKNOWN -> true
        HardwareVolume.MISSING, HardwareVolume.UNUSABLE -> false
    }

internal fun BitPerfectOutput.requestFixedVolumeApproval(context: Context, device: UsbDevice) {
    refreshFixedVolumeDevice(context, device)
    offerFixedVolumeApproval()
}

internal fun BitPerfectOutput.offerFixedVolumeApproval() {
    val info = _fixedVolumeDevice.value ?: return
    if (!info.approved && declinedDuringAttachment != info.key) {
        _fixedVolumeApprovalRequest.value = info
    }
}

/** Changes whenever the attached DAC, or what Direct USB is allowed to do with it, does. */
internal fun BitPerfectOutput.usbAccessSignatureImpl(context: Context): String? {
    val manager = UsbDirectDevices.manager(context) ?: return null
    val device = UsbDirectDevices.audioDevice(manager) ?: return null
    return "${device.deviceId}:${manager.hasPermission(device)}:${isFixedVolumeApproved(context, device)}"
}

/** Explicit approval, once per connected DAC, after a warning dialog. */
internal fun BitPerfectOutput.approveFixedVolumeImpl(context: Context) {
    val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
    val key = deviceKey(device)
    val request = _fixedVolumeApprovalRequest.value
    if (request != null && request.key != key) return
    DacCapabilityStore.fixedVolumePrefs(context).edit()
        .putBoolean(key, true).apply()
    declinedDuringAttachment = null
    _fixedVolumeApprovalRequest.value = null
    refreshReady(context)
    UsbDirectDevices.onChanged?.invoke()
}

/** Called by Settings or Audio Pipeline to request fixed-volume approval for the attached DAC. */
internal fun BitPerfectOutput.requestCurrentFixedVolumeApprovalImpl(context: Context? = null) {
    if (_fixedVolumeDevice.value == null && context != null) {
        val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
        if (device != null) synchronized(this) { refreshFixedVolumeDevice(context, device) }
    }
    _fixedVolumeDevice.value?.takeIf { !it.approved }?.let {
        declinedDuringAttachment = null
        _fixedVolumeApprovalRequest.value = it
    }
}

internal fun BitPerfectOutput.dismissFixedVolumeApprovalImpl() {
    declinedDuringAttachment = _fixedVolumeApprovalRequest.value?.key
    _fixedVolumeApprovalRequest.value = null
}

internal fun BitPerfectOutput.revokeFixedVolumeImpl(context: Context) {
    val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
    DacCapabilityStore.fixedVolumePrefs(context).edit()
        .remove(deviceKey(device)).apply()
    refreshReady(context)
    UsbDirectDevices.onChanged?.invoke()
}

/** The DAC's Feature Unit volume while direct USB output is open; null otherwise. */

/**
 * A DAC known to have a volume control may miss it once, still settling after
 * a claim: that is retried. Only when it stays away is the listener asked
 * whether to play at a fixed volume, which retrying cannot answer. Any other
 * [failure] is returned as it is.
 */
internal fun BitPerfectOutput.answerMissingVolume(
    context: Context,
    device: UsbDevice,
    reopen: BitPerfectOutput.ReopenState,
    failure: UsbFailureClass,
): UsbFailureClass {
    if (failure != UsbFailureClass.VOLUME) return failure
    val facts = hardwareVolumeFacts(context)
    val key = deviceKey(device)
    val reported = UsbdacSessionHost.cachedCapabilities(device.deviceId)?.hasHardwareVolume == true
    if ((reported || facts.known(key) == HardwareVolume.USABLE) && !reopen.volumeRetried) {
        reopen.volumeRetried = true
        return failure
    }
    val approved = isFixedVolumeApproved(context, device)
    // A control the DAC itself lists is not remembered as missing, or one bad moment would
    // ask for approval on every later plug-in.
    if (!reported || approved) {
        facts.noteMissing(key)
        _usbHasHardwareVolume.value = false
    }
    // Approved already: the next claim leaves the DAC at its own level.
    if (approved) return failure
    synchronized(this) { requestFixedVolumeApproval(context, device) }
    return UsbFailureClass.DENIED
}

/** Where a change on [transport] is saved: its own memory, however late it arrives. */

internal fun BitPerfectOutput.sinkLevel(transport: BitPerfectTransport): Float? {
    if (transport.driver != BitPerfectDriver.ANDROID_MIXER) return null
    return sinkVolume?.takeIf { it.transport === transport }?.level ?: DacMemory.MEDIA_DEFAULT
}

internal fun BitPerfectOutput.sinkGain(transport: BitPerfectTransport): Double? {
    if (transport.driver != BitPerfectDriver.ANDROID_MIXER) return null
    return sinkVolume?.takeIf { it.transport === transport }?.gain
        ?: BitPerfectPcm.softwareGain(DacMemory.MEDIA_DEFAULT)
}

internal fun BitPerfectOutput.currentAndroidStreamState(audio: AudioManager?): Triple<Int, Int, Boolean>? {
    if (audio == null) return null
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    if (max <= 0) return null
    val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    val muted = runCatching { audio.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(false)
    return Triple(current, max, muted)
}

internal fun BitPerfectOutput.mixerVolumeDbSteps(audio: AudioManager?): FloatArray? {
    if (audio == null || Build.VERSION.SDK_INT < 28) return null
    val usb = MixerTransport.usbDevice(audio) ?: return null
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    if (max <= 0) return null
    val cached = mixerDbTableCache.computeIfAbsent(usb.type to max) {
        val raw = FloatArray(max + 1) { index ->
            runCatching { audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, index, usb.type) }
                .getOrDefault(Float.NaN)
        }
        MediaVolumeCurve.validate(raw) ?: FloatArray(0)
    }
    return cached.takeIf { it.size >= 2 }
}


internal fun BitPerfectOutput.resolveDirectHandbackTargetIndexImpl(
    currentIndex: Int,
    maxIndex: Int,
    directLevel: Float,
    isVolumeFixed: Boolean,
): Int? {
    if (isVolumeFixed || maxIndex <= 0 || !directLevel.isFinite()) return null
    val clamped = directLevel.coerceIn(0f, 1f)
    if (clamped >= 1f) return null
    val desired = DacMemory.mediaIndex(clamped, maxIndex)
    return desired.takeIf { currentIndex > desired }
}

/**
 * Resolves the initial `ANDROID_MIXER` software volume level from Android's live `STREAM_MUSIC`
 * state, applying a one-time lower-only cap only when handing back directly from Direct USB.
 * Falls back safely to [DacMemory.MEDIA_DEFAULT] only when neither live stream nor in-session
 * state is readable (never failing loud at unity on an unsettled route).
 */
internal fun BitPerfectOutput.resolveAndroidMixerInitialLevelImpl(
    isVolumeFixed: Boolean,
    currentStreamVolume: Int?,
    maxStreamVolume: Int?,
    isStreamMuted: Boolean,
    directHandbackCap: Float?,
    sessionLevel: Float?,
    sessionMatchesStream: Boolean,
): Float {
    if (isVolumeFixed) return 1f
    val live = if (currentStreamVolume != null && maxStreamVolume != null && maxStreamVolume > 0) {
        if (isStreamMuted) 0f else (currentStreamVolume.toFloat() / maxStreamVolume).coerceIn(0f, 1f)
    } else {
        null
    }
    if (directHandbackCap != null && directHandbackCap.isFinite()) {
        val base = live ?: 1f
        return minOf(base, directHandbackCap.coerceIn(0f, 1f))
    }
    if (sessionLevel != null && sessionLevel.isFinite() && sessionMatchesStream) {
        return sessionLevel.coerceIn(0f, 1f)
    }
    return live ?: DacMemory.MEDIA_DEFAULT
}

internal fun BitPerfectOutput.initialAndroidMixerLevelLocked(context: Context, audio: AudioManager?): Float {
    val attachedUsbId = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)?.deviceId
    val handbackCapLevel = attachedUsbId?.let { directHandbackCap.consume(it) }
    val onDac = audio != null && mediaOnDac(audio)
    var streamState = if (onDac) currentAndroidStreamState(audio) else null
    if (handbackCapLevel != null && onDac && streamState != null) {
        val target = resolveDirectHandbackTargetIndex(
            currentIndex = streamState.first,
            maxIndex = streamState.second,
            directLevel = handbackCapLevel,
            isVolumeFixed = audio!!.isVolumeFixed,
        )
        if (target != null) {
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
            publishMediaVolume()
            streamState = currentAndroidStreamState(audio)
        }
    }
    val session = androidMixerSessionLevel?.takeIf { attachedUsbId != null && it.usbDeviceId == attachedUsbId }
    val sessionMatchesStream = session != null && (
        streamState == null ||
            (session.streamIndex == streamState.first && session.streamMuted == streamState.third)
        )
    return resolveAndroidMixerInitialLevel(
        isVolumeFixed = audio?.isVolumeFixed == true,
        currentStreamVolume = streamState?.first,
        maxStreamVolume = streamState?.second,
        isStreamMuted = streamState?.third == true,
        directHandbackCap = handbackCapLevel,
        sessionLevel = session?.level,
        sessionMatchesStream = sessionMatchesStream,
    )
}

internal fun BitPerfectOutput.directHandbackLevel(direct: UsbdacDirectTransport): Float? {
    val hw = direct.volume
    if (hw != null && hw.available) {
        if ((hw.hasMute && hw.muted) || DacVolume.muted.value) return 0f
        return DacVolume.level.value?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)
            ?: DacVolume.fractionOf(hw)
    }
    if (direct.softwareVolume) return direct.softwareLevel.coerceIn(0f, 1f)
    return null
}

/**
 * Whether USB still lists the DAC. Android drops its output a moment after
 * USB does, and in between the DAC cannot be told apart from a new one.
 */
internal fun BitPerfectOutput.usbDacPresent(context: Context): Boolean =
    UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) != null

internal fun BitPerfectOutput.clearUsbAndroidVolumeState() {
    directHandbackCap.clear()
    androidMixerSessionLevel = null
    volumeState.leave(VolumeKind.ANDROID_MEDIA)
    publishMediaVolume()
}

internal fun BitPerfectOutput.onTransportAdvancing(context: Context, transport: BitPerfectTransport) {
    synchronized(this) {
        if (active !== transport) return
        activeAdvancingGeneration = transport.generation
        if (transport is UsbdacDirectTransport) {
            recordProvenExactPcmLocked(context, transport)
            if (transport.compatibilityMode == UsbCompatibilityMode.EXTENDED) {
                standardFailureCountsByDeviceId.remove(transport.usbDeviceId)
                if (autoExtendedDeviceIds.remove(transport.usbDeviceId)) {
                    val attached = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
                        ?.takeIf { it.deviceId == transport.usbDeviceId }
                    if (attached != null) {
                        val id = usbDacId(attached)
                        val memory = dacMemory(context)
                        if (!memory.hasSavedCompatibilityMode(id)) {
                            memory.saveCompatibilityMode(id, UsbCompatibilityMode.EXTENDED)
                            _usbCompatibilityChoice.value = UsbCompatibilityMode.EXTENDED
                            cachedUsbOptions = resolveUsbOptions(context, attached)
                            com.music.bitchord.data.AppDiagnostics.recordPlayback(
                                "USB Extended compatibility proven and saved for usb=${transport.usbIds}",
                            )
                        }
                    }
                }
            }
        } else if (transport.driver == BitPerfectDriver.DIRECT_PCM && directHandbackCap.isPending) {
            applyDirectHandbackCapIfDue(context)
        }
    }
}

/**
 * Performs a single best-effort lower-only handoff of Android's visible `STREAM_MUSIC` slider
 * strictly when Direct USB just handed a still-attached DAC back to Android. Never raises volume,
 * never engages a software guard, and never runs on fresh USB plug-in.
 */
internal fun BitPerfectOutput.applyDirectHandbackCapIfDue(context: Context) {
    synchronized(this) {
        if (!directHandbackCap.isPending) return
        val open = active
        if (open is UsbdacDirectTransport || open?.driver == BitPerfectDriver.ANDROID_MIXER) return
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        if (!mediaOnDac(audio)) return
        val attached = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice) ?: return
        val capLevel = directHandbackCap.consume(attached.deviceId) ?: return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val target = resolveDirectHandbackTargetIndex(
            currentIndex = current,
            maxIndex = max,
            directLevel = capLevel,
            isVolumeFixed = audio.isVolumeFixed,
        ) ?: return
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
        publishMediaVolume()
    }
}

/** Refreshes UI volume listeners when Android's media volume changes externally. */
internal fun BitPerfectOutput.onMediaVolumeChanged(context: Context) {
    synchronized(this) {
        try {
            val audio = context.getSystemService(AudioManager::class.java) ?: return
            val open = active
            if (open !is UsbdacDirectTransport && open?.driver != BitPerfectDriver.ANDROID_MIXER) {
                val streamState = currentAndroidStreamState(audio)
                val session = androidMixerSessionLevel
                if (session != null && streamState != null &&
                    (session.streamIndex != streamState.first || session.streamMuted != streamState.third)
                ) {
                    androidMixerSessionLevel = null
                }
                if (directHandbackCap.isPending && !normalOutputPending(context)) {
                    applyDirectHandbackCapIfDue(context)
                }
            }
        } finally {
            publishMediaVolume()
        }
    }
}

/**
 * Whether ReChord's media is on the USB DAC: Android routes media there and
 * the listener's pick, or the newest connection, does not send it elsewhere.
 */
internal fun BitPerfectOutput.mediaOnDac(audio: AudioManager): Boolean {
    val wanted = selectedOutputKind(audio) ?: AudioRouting.newestKind
    return (wanted == null || wanted == AudioRouting.Kind.USB) && mediaTargetsUsb(audio)
}

internal fun BitPerfectOutput.mediaTargetsUsb(audio: AudioManager): Boolean {
    val target = if (Build.VERSION.SDK_INT >= 33) {
        val media = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .build()
        audio.getAudioDevicesForAttributes(media).firstOrNull()?.type
    } else {
        AudioRouting.activeOf(AudioRouting.outputDevices(audio), null)?.type
    }
    return target != null && AudioRouting.kindOf(target) == AudioRouting.Kind.USB
}


internal fun BitPerfectOutput.dacMemory(context: Context): DacMemory = memoryInstance ?: synchronized(memoryLock) {
    memoryInstance ?: DacMemory(
        object : DacMemory.Store {
            private val prefs = context.applicationContext
                .let(DacCapabilityStore::memoryPrefs)

            override fun get(key: String): String? = prefs.getString(key, null)
            override fun put(key: String, value: String) = prefs.edit().putString(key, value).apply()
            override fun clear() = prefs.edit().clear().apply()
        },
        stamp = "${BuildConfig.VERSION_CODE}|${Build.FINGERPRINT}",
    ).also { memoryInstance = it }
}

internal fun BitPerfectOutput.usbDacId(device: UsbDevice): DacId = DacId.usb(
    model = "${device.vendorId}:${device.productId}:${device.manufacturerName.orEmpty()}:" +
        device.productName.orEmpty(),
    serial = runCatching { device.serialNumber }.getOrNull().orEmpty(),
)

/** Which DAC a candidate's attachment stands for, the same one whichever path reaches it. */
internal fun BitPerfectOutput.dacId(context: Context, audio: AudioManager?, attachment: String): DacId? {
    val wired = attachment.startsWith(WIRED_ATTACHMENT)
    val device = audio?.let {
        if (wired) ExclusiveTransport.wiredHiResDevice(it) else MixerTransport.usbDevice(it)
    }
    if (!wired) {
        val manager = UsbDirectDevices.manager(context)
        val direct = manager?.let(UsbDirectDevices::audioDevice)
        // With several USB devices attached, the USB identity must belong to
        // the output Android names; Direct USB has no Android output.
        val matches = direct != null && (device == null || manager.deviceList.size == 1 ||
            direct.productName?.let { device.productName?.toString()?.contains(it) } == true)
        if (matches) return usbDacId(requireNotNull(direct))
    }
    if (device == null) return null
    val address = if (Build.VERSION.SDK_INT >= 28) device.address.orEmpty() else ""
    return DacId.output(device.type, device.productName?.toString().orEmpty(), address)
}

internal fun BitPerfectOutput.shouldPersistFailureImpl(candidate: RouteCandidate): Boolean =
    candidate.driver != BitPerfectDriver.USB_DIRECT &&
        !(candidate.driver == BitPerfectDriver.DIRECT_PCM &&
            candidate.attachment.startsWith(RouteMemory.ANDROID_ATTACHMENT)) &&
        !candidate.attachment.startsWith(WIRED_ATTACHMENT)

internal fun BitPerfectOutput.saveLastingFailure(candidate: RouteCandidate, reason: SkipReason) {
    // Direct USB, USB Direct PCM, and internal/wired DAC failures stay in-process
    // (RouteMemory) and are never saved to disk so format-change AudioFlinger races,
    // attach/handback races, setting changes, or replugs never poison a DAC on disk.
    if (!shouldPersistFailure(candidate)) return
    val context = appContextForApprovals ?: return
    val audio = context.getSystemService(AudioManager::class.java)
    val id = dacId(context, audio, candidate.attachment) ?: return
    dacMemory(context).saveFailure(id, candidate, reason)
}


internal fun BitPerfectOutput.leadInMs(transport: BitPerfectTransport): Int {
    synchronized(this) {
        val (_, id) = leadTarget?.takeIf { it.first === transport } ?: return 0
        val format = BitPerfectOutput.LeadFormat(
            id.read.first(), transport.driver, transport.sampleRate, transport.outputBits, transport.validBits,
        )
        if (format == leadHeard) return 0
        // Not heard until played through: a reopen during the silence gets it again.
        leadHeard = null
        leadDue = transport to format
        val context = appContextForApprovals ?: return 0
        return dacMemory(context).leadInMs(id)
    }
}

internal fun BitPerfectOutput.leadInPlayed(transport: BitPerfectTransport) {
    synchronized(this) {
        leadDue?.takeIf { it.first === transport }?.let { leadHeard = it.second }
    }
}

internal fun BitPerfectOutput.forgetLeadIn() {
    synchronized(this) {
        leadHeard = null
    }
}

/** The USB DAC whose settings apply: the attached one, held or listed. */
internal fun BitPerfectOutput.attachedUsbDac(context: Context, audio: AudioManager?): DacId? {
    val listed = audio?.let(MixerTransport::usbDevice)
    return dacId(context, audio, ANDROID_USB_ATTACHMENT + listed?.id)
}

internal fun BitPerfectOutput.refreshLeadIn(context: Context, audio: AudioManager?) {
    val id = attachedUsbDac(context, audio)
    if (id == null) leadHeard = null
    _leadInChoice.value = id?.let(dacMemory(context)::leadInMs)
}

/** Takes effect the next time an output opens; playback is left alone. */
internal fun BitPerfectOutput.chooseLeadInImpl(context: Context, millis: Int) {
    synchronized(this) {
        val id = attachedUsbDac(context, context.getSystemService(AudioManager::class.java)) ?: return
        dacMemory(context).saveLeadInMs(id, millis)
        leadHeard = null
        _leadInChoice.value = millis
    }
}

/** A stopped Direct USB stream whose DAC is still claimed, waiting to be retuned. */

internal fun BitPerfectOutput.recordAndroidMixerSessionLevel(level: Float) {
    appContextForApprovals?.let { ctx ->
        val attachedId = UsbDirectDevices.manager(ctx)?.let(UsbDirectDevices::audioDevice)?.deviceId
        val stream = currentAndroidStreamState(ctx.getSystemService(AudioManager::class.java))
        if (attachedId != null && stream != null) {
            androidMixerSessionLevel = BitPerfectOutput.AndroidMixerSessionLevel(
                usbDeviceId = attachedId,
                level = level,
                streamIndex = stream.first,
                streamMuted = stream.third,
            )
        }
    }
}

internal fun BitPerfectOutput.setSoftwareVolumeImpl(level: Float) {
    val clamped = level.coerceIn(0f, 1f)
    val (transport, dac, kind) = volumeTarget ?: run {
        // An output with no name to save under still follows the control.
        sinkVolume?.takeIf { it.transport === active }?.let {
            sinkVolume = it.withLevel(clamped)
            if (it.transport.driver == BitPerfectDriver.ANDROID_MIXER) {
                recordAndroidMixerSessionLevel(clamped)
            }
        }
        return
    }
    if (active !== transport && volumeDac !== transport) return
    if (transport is UsbdacDirectTransport) {
        if (!transport.softwareVolume) return
        transport.softwareLevel = clamped
    } else {
        sinkVolume = sinkVolume?.takeIf { it.transport === transport }?.withLevel(clamped)
            ?: BitPerfectOutput.SinkVolume.of(transport, clamped, dbSteps = null)
        if (transport.driver == BitPerfectDriver.ANDROID_MIXER) {
            recordAndroidMixerSessionLevel(clamped)
        }
    }
    appContextForApprovals?.let { context ->
        val memory = dacMemory(context)
        if (kind != VolumeKind.ANDROID_MEDIA) {
            memory.saveVolume(dac, kind, clamped)
        }
    }
}

internal fun BitPerfectOutput.publishVolume(snapshot: HardwareVolumeSnapshot?) {
    _hardwareVolume.value = snapshot
    _volumeEvents.value += 1
    DacVolume.onSnapshot(snapshot)
}


internal fun BitPerfectOutput.setHardwareVolumeImpl(db: Double) {
    val targetTransport = volumeDac ?: return
    if (pendingVolume.getAndSet(BitPerfectOutput.PendingVolume(targetTransport, db)) != null) return
    volumeExecutor.execute {
        val pending = pendingVolume.getAndSet(null) ?: return@execute
        // A retune hands the same DAC to a new transport; the change follows it.
        val transport = volumeDac
            ?.takeIf { it.usbDeviceId == pending.transport.usbDeviceId } ?: return@execute
        runCatching { transport.setVolume(pending.db) }
            .onSuccess { snapshot ->
                val level = DacVolume.fractionOf(
                    snapshot.copy(currentDb = pending.db.coerceAtMost(snapshot.maxDb)),
                )
                volumeTarget?.takeIf { it.transport === transport }?.let { target ->
                    appContextForApprovals?.let { dacMemory(it).saveVolume(target.dac, target.kind, level) }
                }
                synchronized(this) {
                    if (volumeDac !== transport) return@onSuccess
                    synchronized(DacVolume) {
                        if (pendingVolume.get() == null && pendingMute.get() == null) {
                            publishVolume(snapshot)
                        } else {
                            _hardwareVolume.value = snapshot
                        }
                    }
                }
            }
            .onFailure { Log.w(TAG, "USB volume change failed", it) }
    }
}

/** Mutes or unmutes the active Direct USB DAC's hardware Feature Unit when supported. */
internal fun BitPerfectOutput.setHardwareMuteImpl(muted: Boolean) {
    val targetTransport = volumeDac ?: return
    if (pendingMute.getAndSet(BitPerfectOutput.PendingMute(targetTransport, muted)) != null) return
    volumeExecutor.execute {
        val pending = pendingMute.getAndSet(null) ?: return@execute
        val transport = volumeDac
            ?.takeIf { it.usbDeviceId == pending.transport.usbDeviceId } ?: return@execute
        val snapshot = runCatching { transport.setMute(pending.muted) }
            .onFailure { Log.w(TAG, "USB mute change failed", it) }
            .getOrNull()
            ?: transport.volume
        synchronized(this) {
            if (volumeDac !== transport) return@execute
            synchronized(DacVolume) {
                if (pendingMute.get() == null && pendingVolume.get() == null) {
                    publishVolume(snapshot)
                } else {
                    _hardwareVolume.value = snapshot
                }
            }
        }
    }
}

/** Explains why a stream that is starting on normal output is not on the exclusive one. */
