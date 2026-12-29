package com.music.bitchord.data.sources

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceRegistryLosslessTest {

    @Test
    fun youtubeOnlyAndJioSaavnDoNotCountAsLosslessSources() {
        val configs = listOf(
            SourceConfig(kind = SourceKind.YOUTUBE, enabled = true),
            SourceConfig(kind = SourceKind.JIOSAAVN, enabled = true),
            SourceConfig(kind = SourceKind.QOBUZ, enabled = false),
        )
        assertFalse(SourceRegistry.hasLosslessSource(configs))
    }

    @Test
    fun disabledOrIncompleteAddonDoesNotCountAsLosslessSource() {
        val configs = listOf(
            SourceConfig(kind = SourceKind.YOUTUBE, enabled = true),
            SourceConfig(kind = SourceKind.ADDON, baseUrl = "https://addon.example", enabled = false),
            SourceConfig(kind = SourceKind.ADDON, baseUrl = "   ", enabled = true),
        )
        assertFalse(SourceRegistry.hasLosslessSource(configs))
    }

    @Test
    fun enabledCompleteAddonCountsAsLosslessSource() {
        val configs = listOf(
            SourceConfig(kind = SourceKind.YOUTUBE, enabled = true),
            SourceConfig(kind = SourceKind.ADDON, baseUrl = "https://addon.example", enabled = true),
        )
        assertTrue(SourceRegistry.hasLosslessSource(configs))
    }

    @Test
    fun enabledCompleteCustomModuleCountsAsLosslessSource() {
        val configs = listOf(
            SourceConfig(kind = SourceKind.YOUTUBE, enabled = true),
            SourceConfig(kind = SourceKind.CUSTOM_MODULE, baseUrl = "https://module.example/index.json", enabled = true),
        )
        assertTrue(SourceRegistry.hasLosslessSource(configs))
    }
}
