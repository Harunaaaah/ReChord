package com.music.bitchord.data.settings

import com.music.bitchord.playback.PeqProfile
import com.music.bitchord.playback.output.AudioOutputStatus
import com.music.bitchord.playback.output.AudioRouting
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stable, reconnect-safe identity for an Android audio output route.
 *
 * [android.media.AudioDeviceInfo.getId] changes every time a Bluetooth headset
 * or USB DAC reconnects, so per-device AutoEQ bindings key off `(routeKind, normalizedName)`.
 */
data class AudioDeviceIdentity(
    /** Canonical persistence key (e.g. `"bluetooth:sony wh-1000xm5"`, `"usb:qudelix-5k"`, `"wired:jack"`, `"phone:speaker"`). */
    val key: String,
    /** Human-readable name reported by Android, or blank when the UI should show a localized generic label. */
    val displayName: String,
    val routeKind: AudioRouting.Kind,
    /** True when the route has no specific hardware name (e.g. built-in speaker or generic 3.5 mm jack). */
    val isGeneric: Boolean = false,
)

/** Saved association between a stable audio output device and a [PeqProfile] ID. */
data class DeviceEqBinding(
    val deviceKey: String,
    val deviceName: String,
    val routeKind: String,
    val peqProfileId: String,
)

/** Effective parametric EQ resolution combining manual selection and per-device auto-switch rules. */
data class EffectivePeqResolution(
    /** Active PEQ profile to feed into [com.music.bitchord.playback.parametricCurve], or null for flat/unshaped. */
    val profile: PeqProfile?,
    /** Non-null when [profile] came from a saved [DeviceEqBinding] for the currently connected device. */
    val matchedBinding: DeviceEqBinding?,
    /** True when a per-device binding is overriding a non-PARAMETRIC [EqualizerMode] (Dynamic/Manual). */
    val overridesNonParametricMode: Boolean,
)

/**
 * Single source of truth for per-device AutoEQ device identity, persistence serialization,
 * and effective profile resolution across [com.music.bitchord.playback.audio.SessionDsp],
 * [com.music.bitchord.ui.screens.EqualizerScreen], [com.music.bitchord.ui.components.dialogs.AudioPipelineDialog],
 * and [com.music.bitchord.ui.app.AppActionMenus].
 */
object DeviceEqProfiles {

    const val KEY_PHONE_SPEAKER = "phone:speaker"
    const val KEY_WIRED_JACK = "wired:jack"

    private val whitespaceRegex = Regex("\\s+")
    private val genericNames = setOf(
        "",
        "system default",
        "phone",
        "this phone",
        "speaker",
        "built-in speaker",
        "wired",
        "wired headset",
        "wired headphones",
        "headphones",
        "headset",
    )

    /** Resolves the currently active audio route into a stable [AudioDeviceIdentity], or null if unknown (`OTHER`). */
    fun resolveDeviceIdentity(
        output: AudioOutputStatus.Snapshot,
        bitPerfectActive: Boolean = false,
        bitPerfectDeviceName: String? = null,
    ): AudioDeviceIdentity? {
        if (bitPerfectActive && !bitPerfectDeviceName.isNullOrBlank()) {
            val clean = bitPerfectDeviceName.trim()
            return AudioDeviceIdentity(
                key = normalizeDeviceKey(AudioRouting.Kind.USB, clean),
                displayName = clean,
                routeKind = AudioRouting.Kind.USB,
                isGeneric = false,
            )
        }
        val rawName = output.deviceName.trim()
        val normalizedLower = normalizeToken(rawName)
        return when (output.routeKind) {
            AudioRouting.Kind.PHONE -> AudioDeviceIdentity(
                key = KEY_PHONE_SPEAKER,
                displayName = "",
                routeKind = AudioRouting.Kind.PHONE,
                isGeneric = true,
            )
            AudioRouting.Kind.WIRED -> {
                if (normalizedLower in genericNames) {
                    AudioDeviceIdentity(
                        key = KEY_WIRED_JACK,
                        displayName = "",
                        routeKind = AudioRouting.Kind.WIRED,
                        isGeneric = true,
                    )
                } else {
                    AudioDeviceIdentity(
                        key = normalizeDeviceKey(AudioRouting.Kind.WIRED, rawName),
                        displayName = rawName,
                        routeKind = AudioRouting.Kind.WIRED,
                        isGeneric = false,
                    )
                }
            }
            AudioRouting.Kind.BLUETOOTH,
            AudioRouting.Kind.USB,
            AudioRouting.Kind.HDMI,
            -> {
                if (normalizedLower.isEmpty() || normalizedLower == "system default") {
                    AudioDeviceIdentity(
                        key = "${output.routeKind.name.lowercase(Locale.ROOT)}:default",
                        displayName = "",
                        routeKind = output.routeKind,
                        isGeneric = true,
                    )
                } else {
                    AudioDeviceIdentity(
                        key = normalizeDeviceKey(output.routeKind, rawName),
                        displayName = rawName,
                        routeKind = output.routeKind,
                        isGeneric = false,
                    )
                }
            }
            AudioRouting.Kind.OTHER -> {
                if (normalizedLower in genericNames) {
                    null
                } else {
                    AudioDeviceIdentity(
                        key = normalizeDeviceKey(AudioRouting.Kind.OTHER, rawName),
                        displayName = rawName,
                        routeKind = AudioRouting.Kind.OTHER,
                        isGeneric = false,
                    )
                }
            }
        }
    }

    /** Produces a stable, case-insensitive, whitespace-normalized persistence key. */
    fun normalizeDeviceKey(kind: AudioRouting.Kind, rawName: String): String {
        val clean = normalizeToken(rawName)
        return when {
            kind == AudioRouting.Kind.PHONE -> KEY_PHONE_SPEAKER
            kind == AudioRouting.Kind.WIRED && clean in genericNames -> KEY_WIRED_JACK
            clean.isEmpty() -> "${kind.name.lowercase(Locale.ROOT)}:default"
            else -> "${kind.name.lowercase(Locale.ROOT)}:$clean"
        }
    }

    private fun normalizeToken(raw: String): String =
        raw.trim().replace(whitespaceRegex, " ").lowercase(Locale.ROOT)

    /**
     * Resolves the effective PEQ profile for the active route:
     * - When [autoSwitchEnabled] is true and [activeDevice] matches a saved [DeviceEqBinding]
     *   whose target profile still exists, that bound profile wins (even across mode changes),
     *   guaranteeing instant switching on Bluetooth/USB/wired attach.
     * - When [activeDevice] has NO binding (e.g. disconnected headphones falling back to phone speaker):
     *   - If [mode] != [EqualizerMode.PARAMETRIC], returns null so the user's Dynamic/Manual EQ resumes cleanly.
     *   - If [mode] == [EqualizerMode.PARAMETRIC]:
     *     - Returns `activePeqId` only when it resolves to an existing profile that is NOT exclusively
     *       bound to another device (unless auto-switch is disabled); never falls back to `profiles[0]`
     *       when `activePeqId` is null, so unbinding the last headset never leaks its curve onto the speaker.
     */
    fun resolveEffectivePeq(
        mode: EqualizerMode,
        profiles: List<PeqProfile>,
        activePeqId: String?,
        autoSwitchEnabled: Boolean,
        bindings: List<DeviceEqBinding>,
        activeDevice: AudioDeviceIdentity?,
    ): EffectivePeqResolution {
        if (profiles.isEmpty()) {
            return EffectivePeqResolution(profile = null, matchedBinding = null, overridesNonParametricMode = false)
        }
        val byId = profiles.associateBy { it.id }

        if (autoSwitchEnabled && activeDevice != null) {
            val matched = bindings.firstOrNull { it.deviceKey == activeDevice.key }
            val boundProfile = matched?.let { byId[it.peqProfileId] }
            if (matched != null && boundProfile != null) {
                return EffectivePeqResolution(
                    profile = boundProfile,
                    matchedBinding = matched,
                    overridesNonParametricMode = mode != EqualizerMode.PARAMETRIC,
                )
            }
        }

        if (mode != EqualizerMode.PARAMETRIC) {
            return EffectivePeqResolution(profile = null, matchedBinding = null, overridesNonParametricMode = false)
        }

        val selected = activePeqId?.let { byId[it] }
        if (!autoSwitchEnabled) {
            return EffectivePeqResolution(profile = selected, matchedBinding = null, overridesNonParametricMode = false)
        }

        // Guard against leaking another device's headphone compensation curve onto an unbound route:
        // if activePeqId is bound to another device (e.g. legacy state before pin-clear), return flat.
        val boundElsewhere = selected != null &&
            bindings.any { it.peqProfileId == selected.id && it.deviceKey != activeDevice?.key }
        return EffectivePeqResolution(
            profile = if (boundElsewhere) null else selected,
            matchedBinding = null,
            overridesNonParametricMode = false,
        )
    }

    /** Inserts or updates a device binding, preserving recency order with the updated device first. */
    fun upsertBinding(
        existing: List<DeviceEqBinding>,
        device: AudioDeviceIdentity,
        peqProfileId: String,
    ): List<DeviceEqBinding> {
        val next = DeviceEqBinding(
            deviceKey = device.key,
            deviceName = device.displayName,
            routeKind = device.routeKind.name,
            peqProfileId = peqProfileId,
        )
        return listOf(next) + existing.filterNot { it.deviceKey == device.key }
    }

    /** Removes any binding for [deviceKey]. */
    fun removeBinding(existing: List<DeviceEqBinding>, deviceKey: String): List<DeviceEqBinding> =
        existing.filterNot { it.deviceKey == deviceKey }

    /** Prunes any binding referencing a deleted [peqProfileId] or missing profile IDs. */
    fun pruneDanglingBindings(
        existing: List<DeviceEqBinding>,
        validProfileIds: Set<String>,
    ): List<DeviceEqBinding> = existing.filter { it.peqProfileId in validProfileIds }

    fun parseBindingsJson(raw: String?): List<DeviceEqBinding> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val seen = HashSet<String>()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val key = obj.optString("deviceKey", "").trim().takeIf { it.isNotEmpty() } ?: continue
                    if (!seen.add(key)) continue
                    val profileId = obj.optString("peqProfileId", "").trim().takeIf { it.isNotEmpty() } ?: continue
                    val name = obj.optString("deviceName", "").trim()
                    val kind = obj.optString("routeKind", AudioRouting.Kind.OTHER.name).trim()
                        .ifEmpty { AudioRouting.Kind.OTHER.name }
                    add(
                        DeviceEqBinding(
                            deviceKey = key,
                            deviceName = name,
                            routeKind = kind,
                            peqProfileId = profileId,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun serializeBindingsJson(bindings: List<DeviceEqBinding>): String {
        val arr = JSONArray()
        for (binding in bindings) {
            val obj = JSONObject()
            obj.put("deviceKey", binding.deviceKey)
            obj.put("deviceName", binding.deviceName)
            obj.put("routeKind", binding.routeKind)
            obj.put("peqProfileId", binding.peqProfileId)
            arr.put(obj)
        }
        return arr.toString()
    }
}
