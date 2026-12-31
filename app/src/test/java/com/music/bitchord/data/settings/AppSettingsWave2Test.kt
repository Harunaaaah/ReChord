package com.music.bitchord.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies Wave 2 AppSettings facade decomposition invariants:
 * - Low-RAM, constrained-heap, Car, and dedicated DAP devices default to lighter blur on fresh install.
 * - Flagship / normal devices preserve full dynamic blur by default.
 * - Secret and device-local key exclusion sets stay intact across the BackupSyncPrefs split.
 */
class AppSettingsWave2Test {

    @Test
    fun freshInstallLightBlurDefaultsOnlyOnConstrainedDapOrCarDevices() {
        assertFalse(
            AppSettings.shouldDefaultToLightBlur(
                isCarMode = false,
                isLowRam = false,
                isConstrainedDevice = false,
                isDedicatedDap = false,
            ),
        )
        assertTrue(
            AppSettings.shouldDefaultToLightBlur(
                isCarMode = true,
                isLowRam = false,
                isConstrainedDevice = false,
                isDedicatedDap = false,
            ),
        )
        assertTrue(
            AppSettings.shouldDefaultToLightBlur(
                isCarMode = false,
                isLowRam = true,
                isConstrainedDevice = false,
                isDedicatedDap = false,
            ),
        )
        assertTrue(
            AppSettings.shouldDefaultToLightBlur(
                isCarMode = false,
                isLowRam = false,
                isConstrainedDevice = true,
                isDedicatedDap = false,
            ),
        )
        assertTrue(
            AppSettings.shouldDefaultToLightBlur(
                isCarMode = false,
                isLowRam = false,
                isConstrainedDevice = false,
                isDedicatedDap = true,
            ),
        )
    }

    @Test
    fun secretsAndDeviceLocalSetsPreserveBackupExclusions() {
        assertTrue(KEY_LISTENBRAINZ_TOKEN in SECRETS)
        assertTrue(KEY_SPOTIFY_SPDC_TOKEN in SECRETS)
        assertTrue("lastfm_session_key" in SECRETS)

        assertTrue("downloaded_tracks" in DEVICE_LOCAL)
        assertTrue("downloaded_collections" in DEVICE_LOCAL)
        assertTrue(KEY_DOWNLOAD_FOLDER_URI in DEVICE_LOCAL)
        assertTrue(KEY_LOCAL_MUSIC_FOLDERS in DEVICE_LOCAL)
        assertTrue(KEY_ONBOARDING_COMPLETE in DEVICE_LOCAL)
        assertTrue(KEY_BUILT_IN_DAC_MODE in DEVICE_LOCAL)

        // User-facing playback behavior preference is exported/imported across backups.
        assertFalse(KEY_PLAY_ALONGSIDE_OTHER_APPS in SECRETS)
        assertFalse(KEY_PLAY_ALONGSIDE_OTHER_APPS in DEVICE_LOCAL)
        assertFalse(AppSettings.playAlongsideOtherApps.value)
    }

    @Test
    fun refreshRateAndSignatureUrlNormalizationRemainIntact() {
        assertEquals(120, normalizePerformanceRefreshRate(120))
        assertEquals(60, normalizePerformanceRefreshRate(60))
        assertEquals(DEFAULT_PERFORMANCE_REFRESH_RATE, normalizePerformanceRefreshRate(0))
        assertEquals(DEFAULT_PERFORMANCE_REFRESH_RATE, normalizePerformanceRefreshRate(999))
        assertEquals("https://example.com/api", AppSettings.normalizeSignatureApiUrl("  https://example.com/api///  "))
    }
}
