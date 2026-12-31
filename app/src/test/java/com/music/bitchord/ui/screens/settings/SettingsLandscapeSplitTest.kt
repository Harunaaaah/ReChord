package com.music.bitchord.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsLandscapeSplitTest {

    @Test
    fun resolveDetailSettingsCategoryDefaultsToAppearanceWhenNull() {
        assertEquals(SettingsCategory.APPEARANCE, resolveDetailSettingsCategory(null, localOnly = false))
        assertEquals(SettingsCategory.APPEARANCE, resolveDetailSettingsCategory(null, localOnly = true))
    }

    @Test
    fun resolveDetailSettingsCategoryPreservesNestedSubSectionsAndHighlightsParent() {
        assertEquals(SettingsCategory.USB_DAC_AUDIO, resolveDetailSettingsCategory(SettingsCategory.USB_DAC_AUDIO, localOnly = false))
        assertEquals(SettingsCategory.USB_DAC_AUDIO, resolveDetailSettingsCategory(SettingsCategory.USB_DAC_AUDIO, localOnly = true))
        assertEquals(SettingsCategory.PLAYBACK, resolveHighlightedSettingsCategory(SettingsCategory.USB_DAC_AUDIO))

        assertEquals(SettingsCategory.LANGUAGE, resolveDetailSettingsCategory(SettingsCategory.LANGUAGE, localOnly = false))
        assertEquals(SettingsCategory.APPEARANCE, resolveHighlightedSettingsCategory(SettingsCategory.LANGUAGE))
    }

    @Test
    fun resolveDetailSettingsCategoryGuardsLocalOnlyHiddenCategories() {
        assertEquals(SettingsCategory.DOWNLOADS, resolveDetailSettingsCategory(SettingsCategory.DOWNLOADS, localOnly = false))
        assertEquals(SettingsCategory.PLAYBACK, resolveDetailSettingsCategory(SettingsCategory.DOWNLOADS, localOnly = true))
        assertEquals(SettingsCategory.CONTENT_PREFERENCES, resolveDetailSettingsCategory(SettingsCategory.CONTENT_PREFERENCES, localOnly = false))
        assertEquals(SettingsCategory.PLAYBACK, resolveDetailSettingsCategory(SettingsCategory.CONTENT_PREFERENCES, localOnly = true))
    }

    @Test
    fun resolveDetailSettingsCategoryPreservesVisibleCategories() {
        assertEquals(SettingsCategory.LOCAL_MUSIC, resolveDetailSettingsCategory(SettingsCategory.LOCAL_MUSIC, localOnly = true))
        assertEquals(SettingsCategory.STORAGE, resolveDetailSettingsCategory(SettingsCategory.STORAGE, localOnly = false))
        assertEquals(SettingsCategory.DIAGNOSTICS, resolveDetailSettingsCategory(SettingsCategory.DIAGNOSTICS, localOnly = false))
        assertEquals(SettingsCategory.STORAGE, resolveHighlightedSettingsCategory(SettingsCategory.STORAGE))
    }
}
