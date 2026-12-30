package com.music.bitchord.data.settings

import com.music.bitchord.playback.FilterKind
import com.music.bitchord.playback.ParametricBand
import com.music.bitchord.playback.PeqProfile
import com.music.bitchord.playback.output.AudioOutputStatus
import com.music.bitchord.playback.output.AudioRouting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceEqProfilesTest {

    private fun sampleProfile(id: String, name: String) = PeqProfile(
        id = id,
        name = name,
        preampDb = -4.2f,
        bands = listOf(ParametricBand(FilterKind.BELL, 1000f, 3.0f, 1.41f)),
    )

    @Test
    fun `resolveDeviceIdentity creates stable keys across Bluetooth USB Wired Phone and Direct USB`() {
        val phone = DeviceEqProfiles.resolveDeviceIdentity(
            AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.PHONE, deviceName = "System default"),
        )
        assertEquals(DeviceEqProfiles.KEY_PHONE_SPEAKER, phone?.key)
        assertTrue(phone!!.isGeneric)

        val bt1 = DeviceEqProfiles.resolveDeviceIdentity(
            AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.BLUETOOTH, deviceName = "  Sony  WH-1000XM5 "),
        )
        val bt2 = DeviceEqProfiles.resolveDeviceIdentity(
            AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.BLUETOOTH, deviceName = "sony wh-1000xm5"),
        )
        assertEquals("bluetooth:sony wh-1000xm5", bt1?.key)
        assertEquals(bt1?.key, bt2?.key)

        val wiredGeneric = DeviceEqProfiles.resolveDeviceIdentity(
            AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.WIRED, deviceName = "Wired Headphones"),
        )
        assertEquals(DeviceEqProfiles.KEY_WIRED_JACK, wiredGeneric?.key)

        val directUsb = DeviceEqProfiles.resolveDeviceIdentity(
            output = AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.PHONE, deviceName = "System default"),
            bitPerfectActive = true,
            bitPerfectDeviceName = "Qudelix-5K USB DAC",
        )
        assertEquals("usb:qudelix-5k usb dac", directUsb?.key)
        assertEquals(AudioRouting.Kind.USB, directUsb?.routeKind)

        val unknownOther = DeviceEqProfiles.resolveDeviceIdentity(
            AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.OTHER, deviceName = "System default"),
        )
        assertNull(unknownOther)
    }

    @Test
    fun `resolveEffectivePeq preserves legacy behavior when zero device bindings exist`() {
        val p1 = sampleProfile("p1", "Sennheiser HD 600")
        val p2 = sampleProfile("p2", "Sony WH-1000XM5")
        val speaker = DeviceEqProfiles.resolveDeviceIdentity(
            AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.PHONE),
        )

        val legacyParametric = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.PARAMETRIC,
            profiles = listOf(p1, p2),
            activePeqId = "p2",
            autoSwitchEnabled = true,
            bindings = emptyList(),
            activeDevice = speaker,
        )
        assertEquals("p2", legacyParametric.profile?.id)
        assertNull(legacyParametric.matchedBinding)
        assertFalse(legacyParametric.overridesNonParametricMode)

        val legacyManual = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.MANUAL,
            profiles = listOf(p1),
            activePeqId = "p1",
            autoSwitchEnabled = true,
            bindings = emptyList(),
            activeDevice = speaker,
        )
        assertNull(legacyManual.profile)

        // Explicit null fallback stays flat (never auto-activates profiles[0] after unbinding last headset).
        val explicitFlatAfterUnbind = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.PARAMETRIC,
            profiles = listOf(p1, p2),
            activePeqId = null,
            autoSwitchEnabled = true,
            bindings = emptyList(),
            activeDevice = speaker,
        )
        assertNull(explicitFlatAfterUnbind.profile)
    }

    @Test
    fun `select then pin then disconnect never leaks headphone curve onto speaker and disambiguates duplicate names`() {
        val xm5Profile = sampleProfile("autoeq_xm5", "Sony WH-1000XM5")
        val customHd600 = sampleProfile("peq_user_hd600", "Sennheiser HD 600")
        val xm5Device = DeviceEqProfiles.resolveDeviceIdentity(
            AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.BLUETOOTH, deviceName = "WH-1000XM5"),
        )!!
        val phoneDevice = DeviceEqProfiles.resolveDeviceIdentity(
            AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.PHONE),
        )!!
        val bindings = DeviceEqProfiles.upsertBinding(emptyList(), xm5Device, xm5Profile.id)

        // Even if activePeqId still held xm5Profile.id before pin, disconnecting onto phone speaker stays flat.
        val afterSelectPinDisconnect = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.PARAMETRIC,
            profiles = listOf(xm5Profile),
            activePeqId = xm5Profile.id,
            autoSwitchEnabled = true,
            bindings = bindings,
            activeDevice = phoneDevice,
        )
        assertNull(afterSelectPinDisconnect.profile)
        assertNull(afterSelectPinDisconnect.matchedBinding)

        // Explicitly selecting the same profile on phone speaker binds it to speaker too -> active on both.
        val boundToBoth = DeviceEqProfiles.upsertBinding(bindings, phoneDevice, xm5Profile.id)
        val afterExplicitSpeakerSelect = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.PARAMETRIC,
            profiles = listOf(xm5Profile),
            activePeqId = null,
            autoSwitchEnabled = true,
            bindings = boundToBoth,
            activeDevice = phoneDevice,
        )
        assertEquals(xm5Profile.id, afterExplicitSpeakerSelect.profile?.id)
        assertEquals(DeviceEqProfiles.KEY_PHONE_SPEAKER, afterExplicitSpeakerSelect.matchedBinding?.deviceKey)

        // Importing a new file while on a bound device rebinds that device so the new curve is heard immediately.
        val importedFileB = sampleProfile("peq_imported_b", "Custom B")
        val reboundToB = DeviceEqProfiles.upsertBinding(bindings, xm5Device, importedFileB.id)
        val onHeadsetAfterImport = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.PARAMETRIC,
            profiles = listOf(xm5Profile, importedFileB),
            activePeqId = null,
            autoSwitchEnabled = true,
            bindings = reboundToB,
            activeDevice = xm5Device,
        )
        assertEquals(importedFileB.id, onHeadsetAfterImport.profile?.id)
        assertEquals(xm5Device.key, onHeadsetAfterImport.matchedBinding?.deviceKey)

        // Auto-switch off lets explicit activePeqId apply normally.
        val manualOverrideWhenAutoSwitchOff = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.PARAMETRIC,
            profiles = listOf(xm5Profile),
            activePeqId = xm5Profile.id,
            autoSwitchEnabled = false,
            bindings = bindings,
            activeDevice = phoneDevice,
        )
        assertEquals(xm5Profile.id, manualOverrideWhenAutoSwitchOff.profile?.id)

        // Disambiguation preserves user's hand-tuned profile name without overwriting.
        assertEquals(
            "Sennheiser HD 600 (AutoEQ)",
            disambiguatePeqProfileName("Sennheiser HD 600", listOf(customHd600)),
        )
        assertEquals(
            "Sennheiser HD 600 (AutoEQ 2)",
            disambiguatePeqProfileName(
                "Sennheiser HD 600",
                listOf(customHd600, sampleProfile("autoeq_hd600", "Sennheiser HD 600 (AutoEQ)")),
            ),
        )
    }

    @Test
    fun `per-device binding auto-switches on headset connect and falls back cleanly on disconnect`() {
        val xm5Profile = sampleProfile("autoeq_xm5", "Sony WH-1000XM5")
        val speakerFallback = sampleProfile("speaker_warm", "Warm Speaker")
        val xm5Device = DeviceEqProfiles.resolveDeviceIdentity(
            AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.BLUETOOTH, deviceName = "WH-1000XM5"),
        )!!
        val phoneDevice = DeviceEqProfiles.resolveDeviceIdentity(
            AudioOutputStatus.Snapshot(routeKind = AudioRouting.Kind.PHONE),
        )!!
        val bindings = DeviceEqProfiles.upsertBinding(emptyList(), xm5Device, xm5Profile.id)

        // 1. Headset connects while user's base mode is DYNAMIC -> overrides with XM5 AutoEQ.
        val onHeadset = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.DYNAMIC,
            profiles = listOf(xm5Profile),
            activePeqId = null,
            autoSwitchEnabled = true,
            bindings = bindings,
            activeDevice = xm5Device,
        )
        assertEquals("autoeq_xm5", onHeadset.profile?.id)
        assertNotNull(onHeadset.matchedBinding)
        assertTrue(onHeadset.overridesNonParametricMode)

        // 2. Headset disconnects -> phone speaker in DYNAMIC resumes Dynamic EQ (profile = null).
        val disconnectedDynamic = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.DYNAMIC,
            profiles = listOf(xm5Profile),
            activePeqId = null,
            autoSwitchEnabled = true,
            bindings = bindings,
            activeDevice = phoneDevice,
        )
        assertNull(disconnectedDynamic.profile)
        assertNull(disconnectedDynamic.matchedBinding)
        assertFalse(disconnectedDynamic.overridesNonParametricMode)

        // 3. Headset disconnects in PARAMETRIC mode with NO explicit fallback -> flat 0 dB (never leaks XM5 curve onto speaker).
        val disconnectedNoLeak = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.PARAMETRIC,
            profiles = listOf(xm5Profile),
            activePeqId = null,
            autoSwitchEnabled = true,
            bindings = bindings,
            activeDevice = phoneDevice,
        )
        assertNull(disconnectedNoLeak.profile)
        assertNull(disconnectedNoLeak.matchedBinding)

        // 4. Headset disconnects in PARAMETRIC mode WITH explicit speaker fallback -> restores speaker fallback.
        val disconnectedWithFallback = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.PARAMETRIC,
            profiles = listOf(xm5Profile, speakerFallback),
            activePeqId = speakerFallback.id,
            autoSwitchEnabled = true,
            bindings = bindings,
            activeDevice = phoneDevice,
        )
        assertEquals(speakerFallback.id, disconnectedWithFallback.profile?.id)
        assertNull(disconnectedWithFallback.matchedBinding)

        // 5. Disabling auto-switch ignores bindings even while headset is connected.
        val autoSwitchOff = DeviceEqProfiles.resolveEffectivePeq(
            mode = EqualizerMode.DYNAMIC,
            profiles = listOf(xm5Profile),
            activePeqId = null,
            autoSwitchEnabled = false,
            bindings = bindings,
            activeDevice = xm5Device,
        )
        assertNull(autoSwitchOff.profile)
        assertNull(autoSwitchOff.matchedBinding)
    }

    @Test
    fun `binding JSON round-trip and dangling pruning work cleanly`() {
        val bt = AudioDeviceIdentity("bluetooth:airpods pro", "AirPods Pro", AudioRouting.Kind.BLUETOOTH)
        val usb = AudioDeviceIdentity("usb:moondrop dawn pro", "Moondrop Dawn Pro", AudioRouting.Kind.USB)
        var list = DeviceEqProfiles.upsertBinding(emptyList(), bt, "p_airpods")
        list = DeviceEqProfiles.upsertBinding(list, usb, "p_dawn")
        assertEquals(2, list.size)
        assertEquals("usb:moondrop dawn pro", list.first().deviceKey)

        val roundTripped = DeviceEqProfiles.parseBindingsJson(DeviceEqProfiles.serializeBindingsJson(list))
        assertEquals(list, roundTripped)

        // Deleting p_airpods prunes its binding without touching usb.
        val pruned = DeviceEqProfiles.pruneDanglingBindings(roundTripped, setOf("p_dawn"))
        assertEquals(1, pruned.size)
        assertEquals("usb:moondrop dawn pro", pruned.single().deviceKey)
    }
}
