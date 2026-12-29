package com.music.bitchord.playback.audio.bitperfect

import android.content.Context
import android.content.SharedPreferences
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import android.os.Looper
import android.util.Log
import com.music.bitchord.BuildConfig
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.data.settings.BuiltInDacMode
import com.music.bitchord.data.settings.UsbCompatibilityMode
import com.music.bitchord.data.settings.UsbDsdMode
import com.music.bitchord.playback.output.AudioRouting
import com.music.bitchord.playback.audio.bitperfect.route.DeviceProfiles
import com.music.bitchord.playback.audio.bitperfect.usb.ExactPcmSupport
import com.music.bitchord.playback.audio.bitperfect.usb.HardwareVolumeFacts
import com.music.bitchord.playback.audio.bitperfect.usb.PersistedDsdCapabilities
import com.music.bitchord.playback.audio.bitperfect.usb.PersistedPcmCapabilities
import com.music.bitchord.playback.audio.bitperfect.usb.UsbDirectDevices
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacDirectTransport
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacNativeGuard
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacSessionHost
import java.util.WeakHashMap

/**
 * Single owner for cached USB/wired DAC capability, fixed-volume approval, and DAC memory
 * [SharedPreferences], consolidating all 18 previously scattered `getSharedPreferences` lookups.
 */
internal object DacCapabilityStore {
    const val CAPABILITY_PREFS = "rechord_dac_capabilities"
    const val FIXED_VOLUME_PREFS = "rechord_usb_fixed_volume_approvals"
    const val MEMORY_PREFS = "rechord_dac_memory"

    private val lock = Any()
    private val capabilityCache = WeakHashMap<Context, SharedPreferences>()
    private val fixedVolumeCache = WeakHashMap<Context, SharedPreferences>()
    private val memoryCache = WeakHashMap<Context, SharedPreferences>()

    private fun appContextOf(context: Context): Context = context.applicationContext ?: context

    fun capabilityPrefs(context: Context): SharedPreferences {
        val key = appContextOf(context)
        return synchronized(lock) {
            capabilityCache.getOrPut(key) {
                key.getSharedPreferences(CAPABILITY_PREFS, Context.MODE_PRIVATE)
            }
        }
    }

    fun fixedVolumePrefs(context: Context): SharedPreferences {
        val key = appContextOf(context)
        return synchronized(lock) {
            fixedVolumeCache.getOrPut(key) {
                key.getSharedPreferences(FIXED_VOLUME_PREFS, Context.MODE_PRIVATE)
            }
        }
    }

    fun memoryPrefs(context: Context): SharedPreferences {
        val key = appContextOf(context)
        return synchronized(lock) {
            memoryCache.getOrPut(key) {
                key.getSharedPreferences(MEMORY_PREFS, Context.MODE_PRIVATE)
            }
        }
    }

    internal fun clearCacheForTesting() {
        synchronized(lock) {
            capabilityCache.clear()
            fixedVolumeCache.clear()
            memoryCache.clear()
        }
    }
}

internal fun BitPerfectOutput.invalidateWiredCapabilitiesImpl(context: Context) {
    synchronized(this) {
        wiredProbeGeneration++
        wiredCapabilities = null
        probingWiredKey = null
        routeMemory.invalidate { it.attachment.startsWith(WIRED_ATTACHMENT) }
        wiredMixerOnly.clear()
        routeExhausted = false
        val prefs = DacCapabilityStore.capabilityPrefs(context)
        val staleKeys = prefs.all.keys.filter {
            it.startsWith(WIRED_CAP_PREFIX) || it.startsWith(LEGACY_WIRED_CAP_PREFIX)
        }
        if (staleKeys.isNotEmpty()) {
            prefs.edit().apply { staleKeys.forEach(::remove) }.apply()
        }
    }
}

/** Applies a Built-in DAC / headphone jack override immediately, even when PlaybackService is stopped. */
internal fun BitPerfectOutput.onBuiltInDacModeChangedImpl(context: Context) {
    val app = context.applicationContext
    AudioRouting.clearBuiltInOutputSelection()
    invalidateWiredRouteMemory()
    refreshReady(app)
    refreshDacAttached(app)
}


internal fun BitPerfectOutput.wiredKey(device: android.media.AudioDeviceInfo): String {
    val addr = if (Build.VERSION.SDK_INT >= 28) device.address.orEmpty() else ""
    return "${Build.FINGERPRINT}|${device.type}|$addr|${device.productName}"
}

internal fun BitPerfectOutput.loadWiredCapabilities(context: Context, key: String): BitPerfectOutput.WiredCapabilities? {
    val encoded = DacCapabilityStore.capabilityPrefs(context)
        .getString("$WIRED_CAP_PREFIX$key", null) ?: return null
    var aaudio = false
    val rates = LinkedHashMap<Int, Set<Int>>()
    for (part in encoded.split(';')) {
        if (part.startsWith("ex=")) {
            aaudio = part.substringAfter("ex=") == "1"
        } else if (':' in part) {
            val rate = part.substringBefore(':').toIntOrNull() ?: continue
            val depths = part.substringAfter(':').split(',').mapNotNullTo(LinkedHashSet()) { it.toIntOrNull() }
            if (depths.isNotEmpty()) rates[rate] = depths
        }
    }
    return BitPerfectOutput.WiredCapabilities(key, aaudio, rates)
}

internal fun BitPerfectOutput.saveWiredCapabilities(context: Context, caps: BitPerfectOutput.WiredCapabilities) {
    val encoded = buildString {
        append("ex=").append(if (caps.aaudioExclusiveSupported) '1' else '0')
        for ((rate, depths) in caps.directRatesByDepth) {
            append(';').append(rate).append(':').append(depths.joinToString(","))
        }
    }
    DacCapabilityStore.capabilityPrefs(context).edit()
        .putString("$WIRED_CAP_PREFIX${caps.key}", encoded)
        .remove("$LEGACY_WIRED_CAP_PREFIX${caps.key}")
        .apply()
}

internal fun BitPerfectOutput.ensureWiredCapabilities(context: Context, audio: AudioManager?) {
    val wired = audio?.let(ExclusiveTransport::wiredHiResDevice)
    if (wired == null) {
        wiredCapabilities = null
        probingWiredKey = null
        return
    }
    val key = wiredKey(wired)
    if (wiredCapabilities?.key == key) return
    val cached = loadWiredCapabilities(context, key)
    if (cached != null) {
        wiredCapabilities = cached
        return
    }
    // AudioManager.getDirectPlaybackSupport queries the current active route;
    // do not probe or persist wired capabilities while Bluetooth or USB is active.
    val allOutputs = AudioRouting.outputDevices(audio)
    val activeKind = allOutputs
        .let { AudioRouting.activeOf(it, null) }
        ?.let { AudioRouting.kindOf(it, allOutputs) }
    if (activeKind != AudioRouting.Kind.WIRED) return
    // Never open a competing AAudio Exclusive probe while an ExclusiveTransport is active:
    // Android either denies exclusive sharing (permanently recording ex=0) or disconnects live playback.
    if (active is ExclusiveTransport) return
    if (probingWiredKey == key) return
    probingWiredKey = key
    val probeGen = wiredProbeGeneration
    val isPromotedBuiltIn = AudioRouting.isBuiltInDapSink(wired.type, allOutputs.map { it.type })
    val app = context.applicationContext
    probeExecutor.execute {
        val profile = DeviceProfiles.forWiredJack(
            productName = wired.productName?.toString().orEmpty(),
            isPromotedBuiltInSink = isPromotedBuiltIn,
        )
        val directMap = if (Build.VERSION.SDK_INT >= 29) {
            DirectAudioTrackTransport.probeCapabilities(allowFloat = profile.allowFloatDirectPcm)
        } else {
            emptyMap()
        }
        val aborted = synchronized(BitPerfectOutput) {
            val shouldAbort = active is ExclusiveTransport || wiredProbeGeneration != probeGen
            if (shouldAbort && probingWiredKey == key && wiredProbeGeneration == probeGen) {
                probingWiredKey = null
            }
            shouldAbort
        }
        if (aborted) return@execute
        val aaudioOk = if (Build.VERSION.SDK_INT >= 27) {
            runCatching {
                ExclusiveTransport.open(audio, 48_000, 2, 16, convert = true).close()
                true
            }.getOrDefault(false)
        } else {
            false
        }
        val probed = BitPerfectOutput.WiredCapabilities(key, aaudioOk, directMap)
        var persisted = false
        synchronized(BitPerfectOutput) {
            if (probingWiredKey == key && wiredProbeGeneration == probeGen) {
                probingWiredKey = null
                if (active !is ExclusiveTransport) {
                    wiredCapabilities = probed
                    saveWiredCapabilities(app, probed)
                    persisted = true
                    recomputeReady()
                }
            }
        }
        if (persisted) {
            Log.i(
                TAG,
                "Probed & persisted wired DAC (${wired.productName}): aaudioExclusive=$aaudioOk, directRates=${directMap.keys}",
            )
        }
    }
}


internal fun BitPerfectOutput.probeColdStartDsdCapabilitiesIfNeeded(context: Context, dsdBitRate: Int, channels: Int) {
    if (!UsbdacNativeGuard.available || dsdBitRate <= 0 || channels !in 1..2) return
    if (Looper.myLooper() == Looper.getMainLooper()) return
    synchronized(openLock) {
        finishClosingParkedUnderOpenLock()
        val probeTarget = synchronized(this) {
                if (systemOutputOnly || owner != null || openingRequester != null) return@synchronized null
                if (android.os.SystemClock.elapsedRealtime() < rawDsdSuppressedUntilMs) return@synchronized null
                val audio = context.getSystemService(AudioManager::class.java) ?: return@synchronized null
                // Never claim a newly attached DAC while another app or Android mixer is playing audio.
                if (audio.isMusicActive) return@synchronized null
                if (resolveEffectiveMode(context, audio) != BitPerfectMode.USB_DIRECT) return@synchronized null
                val manager = UsbDirectDevices.manager(context) ?: return@synchronized null
                val device = UsbDirectDevices.audioDevice(manager) ?: return@synchronized null
                if (!manager.hasPermission(device)) return@synchronized null
                val options = resolveUsbOptions(context, device)
                if (options.dsdMode == UsbDsdMode.PCM) return@synchronized null
                if (UsbdacSessionHost.cachedCapabilities(device.deviceId) != null) return@synchronized null
                if (UsbdacSessionHost.isProbeCoolingDown(device.deviceId)) return@synchronized null
                val devKey = deviceKey(device)
                val persisted = DacCapabilityStore.capabilityPrefs(context)
                    .getString("$USB_DSD_CAP_PREFIX$devKey", null)
                    ?.let(PersistedDsdCapabilities::decode)
                if (persisted != null && persisted.compatibilityMode == options.compatibilityMode) {
                    return@synchronized null
                }
                Triple(device, capabilityResetGen, options)
            } ?: return
        val (device, capGen, options) = probeTarget
        val probed = UsbdacSessionHost.probeCapabilitiesOnce(context, device, options)
        // Probe opened and closed the USB interface: arm handback so any fallback normal
        // AudioTrack waits for Android to re-attach the DAC instead of playing on speaker.
        handback.start(UsbHandback.FAILED_CLAIM_SETTLE_MS)
        if (probed == null) return
        persistUsbCapabilities(
            context = context,
            device = device,
            capabilities = probed,
            // Some DACs show their control only once a stream is open: a probe proves only that there is one.
            noteVolume = { dac -> if (probed.hasHardwareVolume && !options.copy(requireHardwareVolume = false).keepsStartupVolume) noteUsable(dac) },
            compatibilityMode = options.compatibilityMode,
            expectedResetGen = capGen,
        )
    }
}

/**
 * Lightweight deterministic fingerprint of [device]'s Android USB interface/endpoint descriptors
 * (zero USB I/O). Automatically invalidates persisted PCM capabilities if a dongle switches
 * physical UAC1 <-> UAC2 mode or updates descriptors while keeping the same VID:PID.
 */
internal fun BitPerfectOutput.usbDescriptorSignature(device: UsbDevice): String {
    var hash = -0x340d631b7bdddcdbL // FNV-1a 64-bit offset basis
    fun mix(v: Int) {
        hash = (hash xor (v.toLong() and 0xffffffffL)) * 0x100000001b3L
    }
    mix(device.configurationCount)
    mix(device.interfaceCount)
    for (i in 0 until device.interfaceCount) {
        val iface = device.getInterface(i)
        mix(iface.id)
        mix(iface.alternateSetting)
        mix(iface.interfaceClass)
        mix(iface.interfaceSubclass)
        mix(iface.interfaceProtocol)
        mix(iface.endpointCount)
        for (e in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(e)
            mix(ep.address)
            mix(ep.type)
            mix(ep.maxPacketSize)
            mix(ep.interval)
        }
    }
    return java.lang.Long.toHexString(hash)
}

internal fun BitPerfectOutput.loadPersistedPcmCapabilities(
    context: Context,
    device: UsbDevice,
    compatibilityMode: UsbCompatibilityMode,
): PersistedPcmCapabilities? {
    val devKey = deviceKey(device)
    val expectedSig = usbDescriptorSignature(device)
    return DacCapabilityStore.capabilityPrefs(context)
        .getString("$USB_PCM_CAP_PREFIX$devKey", null)
        ?.let(PersistedPcmCapabilities::decode)
        ?.takeIf {
            it.compatibilityMode == compatibilityMode &&
                it.appVersionCode == BuildConfig.VERSION_CODE &&
                it.descriptorSignature == expectedSig
        }
}

internal fun BitPerfectOutput.persistUsbCapabilities(
    context: Context,
    device: UsbDevice,
    capabilities: dev.usbdac.DacCapabilities,
    noteVolume: HardwareVolumeFacts.(dac: String) -> Unit,
    compatibilityMode: UsbCompatibilityMode,
    expectedResetGen: Long,
) {
    synchronized(this) {
        if (capabilityResetGen != expectedResetGen) return
        val devKey = deviceKey(device)
        val sig = usbDescriptorSignature(device)
        val prefs = DacCapabilityStore.capabilityPrefs(context)
        val existing = prefs.getString("$USB_PCM_CAP_PREFIX$devKey", null)
            ?.let(PersistedPcmCapabilities::decode)
        val pcm = PersistedPcmCapabilities.from(
            capabilities = capabilities,
            compatibilityMode = compatibilityMode,
            appVersionCode = BuildConfig.VERSION_CODE,
            descriptorSignature = sig,
            existing = existing,
        )
        prefs.edit()
            .putString(
                "$USB_DSD_CAP_PREFIX$devKey",
                PersistedDsdCapabilities.from(capabilities, compatibilityMode).encode(),
            )
            .putString("$USB_PCM_CAP_PREFIX$devKey", pcm.encode())
            .apply()
        hardwareVolumeFacts(context).noteVolume(devKey)
    }
}

/** Records a proven `(rate, sourceBits, negotiatedBits)` only once audio has genuinely advanced. */
internal fun BitPerfectOutput.recordProvenExactPcmLocked(context: Context, transport: UsbdacDirectTransport) {
    if (transport.isConverted || transport.dsdMode != DsdTransportMode.NONE) return
    val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
        ?.takeIf { it.deviceId == transport.usbDeviceId } ?: return
    val devKey = deviceKey(device)
    val compat = transport.compatibilityMode
    val sig = usbDescriptorSignature(device)
    val prefs = DacCapabilityStore.capabilityPrefs(context)
    val existing = prefs.getString("$USB_PCM_CAP_PREFIX$devKey", null)
        ?.let(PersistedPcmCapabilities::decode)
    val updated = PersistedPcmCapabilities.from(
        capabilities = transport.capabilities,
        compatibilityMode = compat,
        appVersionCode = BuildConfig.VERSION_CODE,
        descriptorSignature = sig,
        existing = existing,
    ).withConfirmedExactPcm(
        rate = transport.sourceRateHz,
        sourceBits = transport.sourceBits,
        negotiatedBits = transport.negotiatedRequestBits,
    )
    prefs.edit()
        .putString("$USB_PCM_CAP_PREFIX$devKey", updated.encode())
        .apply()
}

/** Clears a saved winning depth if a stream using that depth faults mid-playback. */
internal fun BitPerfectOutput.clearPreferredDepthOnFailureLocked(transport: UsbdacDirectTransport) {
    if (transport.isConverted || transport.dsdMode != DsdTransportMode.NONE) return
    val context = appContextForApprovals ?: return
    val device = UsbDirectDevices.manager(context)?.let(UsbDirectDevices::audioDevice)
        ?.takeIf { it.deviceId == transport.usbDeviceId } ?: return
    val compat = transport.compatibilityMode
    val existing = loadPersistedPcmCapabilities(context, device, compat) ?: return
    val cleared = existing.withoutPreferredWireDepth(
        rate = transport.sourceRateHz,
        sourceBits = transport.sourceBits,
        matchingBits = transport.negotiatedRequestBits,
    )
    if (cleared !== existing) {
        DacCapabilityStore.capabilityPrefs(context).edit()
            .putString("$USB_PCM_CAP_PREFIX${deviceKey(device)}", cleared.encode())
            .apply()
    }
}


internal fun BitPerfectOutput.resolveDsdModeForDevice(
    context: Context,
    device: UsbDevice,
    dsdBitRate: Int,
    channels: Int,
    dsdMode: UsbDsdMode,
): DsdTransportMode {
    val live = UsbdacSessionHost.cachedCapabilities(device.deviceId)
    if (live != null) {
        return UsbdacSessionHost.resolveDsdMode(live, dsdBitRate, channels, dsdMode)
    }
    val compat = resolveUsbOptions(context, device).compatibilityMode
    val persisted = DacCapabilityStore.capabilityPrefs(context)
        .getString("$USB_DSD_CAP_PREFIX${deviceKey(device)}", null)
        ?.let(PersistedDsdCapabilities::decode)
        ?.takeIf { it.compatibilityMode == compat }
    return UsbdacSessionHost.resolveDsdMode(persisted, dsdBitRate, channels, dsdMode)
}

