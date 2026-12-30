package com.music.bitchord

import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.PlayerTheme
import com.music.bitchord.data.settings.SeekbarStyle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutSettingsWiringTest {

    @Test
    fun `seekbar style applies and persists with the default layout settings`() {
        val prefsField = AppSettings::class.java.getDeclaredField("prefs").apply { isAccessible = true }
        val previousPrefs = runCatching { prefsField.get(AppSettings) }.getOrNull()
        val previousStyle = AppSettings.seekbarStyle.value
        val prefs = MemoryPrefs()
        try {
            prefsField.set(AppSettings, prefs)
            AppSettings.applyNowPlayingLayoutSettings(
                layout = NowPlayingLayout.DEFAULT,
                defaultHideVolume = false,
                vinylHideVolume = false,
                posterHideVolume = false,
                fullBleed = true,
                theme = PlayerTheme.DEFAULT,
                coverOverCellular = false,
                canvasAutoHide = false,
                seekbarStyle = SeekbarStyle.CLASSIC,
            )
            assertTrue(AppSettings.seekbarStyle.value == SeekbarStyle.CLASSIC)
            assertTrue(prefs.getString("seekbar_style", null) == "CLASSIC")
        } finally {
            if (previousPrefs != null) prefsField.set(AppSettings, previousPrefs)
            AppSettings.seekbarStyle.value = previousStyle
        }
    }

    @Test
    fun `applyNowPlayingLayoutSettings persists native aspect and seekbar style together`() {
        val prefsField = AppSettings::class.java.getDeclaredField("prefs").apply { isAccessible = true }
        val previousPrefs = runCatching { prefsField.get(AppSettings) }.getOrNull()
        val previousNativeAspect = AppSettings.nativeAspectArtwork.value
        val previousStyle = AppSettings.seekbarStyle.value
        val previousLayout = AppSettings.nowPlayingLayout.value
        val previousFullBleed = AppSettings.fullBleedArtwork.value
        val previousTheme = AppSettings.playerTheme.value
        val previousCellular = AppSettings.canvasOverCellular.value
        val previousAutoHide = AppSettings.spotifyCanvasAutoHide.value
        val previousEffectiveAutoHide = AppSettings.effectiveSpotifyCanvasAutoHide.value
        val prefs = MemoryPrefs()
        try {
            prefsField.set(AppSettings, prefs)
            AppSettings.applyNowPlayingLayoutSettings(
                layout = NowPlayingLayout.DEFAULT,
                defaultHideVolume = false,
                vinylHideVolume = false,
                posterHideVolume = false,
                fullBleed = false,
                theme = PlayerTheme.DEFAULT,
                coverOverCellular = false,
                canvasAutoHide = false,
                nativeAspect = true,
                seekbarStyle = SeekbarStyle.BOLD,
            )
            assertTrue(AppSettings.nativeAspectArtwork.value)
            assertTrue(AppSettings.seekbarStyle.value == SeekbarStyle.BOLD)
            assertTrue(prefs.getBoolean("native_aspect_artwork", false))
            assertTrue(prefs.getString("seekbar_style", null) == "BOLD")

            AppSettings.applyNowPlayingLayoutSettings(
                layout = NowPlayingLayout.DEFAULT,
                defaultHideVolume = false,
                vinylHideVolume = false,
                posterHideVolume = false,
                fullBleed = true,
                theme = PlayerTheme.DEFAULT,
                coverOverCellular = false,
                canvasAutoHide = false,
                nativeAspect = false,
                seekbarStyle = SeekbarStyle.CLASSIC,
            )
            assertFalse(AppSettings.nativeAspectArtwork.value)
            assertTrue(AppSettings.seekbarStyle.value == SeekbarStyle.CLASSIC)
            assertFalse(prefs.getBoolean("native_aspect_artwork", true))
            assertTrue(prefs.getString("seekbar_style", null) == "CLASSIC")
        } finally {
            if (previousPrefs != null) prefsField.set(AppSettings, previousPrefs)
            AppSettings.nativeAspectArtwork.value = previousNativeAspect
            AppSettings.seekbarStyle.value = previousStyle
            AppSettings.nowPlayingLayout.value = previousLayout
            AppSettings.fullBleedArtwork.value = previousFullBleed
            AppSettings.playerTheme.value = previousTheme
            AppSettings.canvasOverCellular.value = previousCellular
            AppSettings.spotifyCanvasAutoHide.value = previousAutoHide
            AppSettings.effectiveSpotifyCanvasAutoHide.value = previousEffectiveAutoHide
        }
    }

    @Test
    fun `setSeekbarStyle updates live state and persists immediately`() {
        val prefsField = AppSettings::class.java.getDeclaredField("prefs").apply { isAccessible = true }
        val previousPrefs = runCatching { prefsField.get(AppSettings) }.getOrNull()
        val previousStyle = AppSettings.seekbarStyle.value
        val prefs = MemoryPrefs()
        try {
            prefsField.set(AppSettings, prefs)
            AppSettings.setSeekbarStyle(SeekbarStyle.BOLD)
            assertTrue(AppSettings.seekbarStyle.value == SeekbarStyle.BOLD)
            assertTrue(prefs.getString("seekbar_style", null) == "BOLD")

            AppSettings.setSeekbarStyle(SeekbarStyle.CLASSIC)
            assertTrue(AppSettings.seekbarStyle.value == SeekbarStyle.CLASSIC)
            assertTrue(prefs.getString("seekbar_style", null) == "CLASSIC")
        } finally {
            if (previousPrefs != null) prefsField.set(AppSettings, previousPrefs)
            AppSettings.seekbarStyle.value = previousStyle
        }
    }

    @Test
    fun `applyNowPlayingLayoutSettings updates effectiveSpotifyCanvasAutoHide live`() {
        val prefsField = AppSettings::class.java.getDeclaredField("prefs").apply { isAccessible = true }
        val prevPrefs = runCatching { prefsField.get(AppSettings) }.getOrNull()
        val prevLayout = AppSettings.nowPlayingLayout.value
        val prevAutoHide = AppSettings.spotifyCanvasAutoHide.value
        val prevEffective = AppSettings.effectiveSpotifyCanvasAutoHide.value
        val prevDisable = AppSettings.disableSpotifyCanvas.value
        val prevFullBleed = AppSettings.fullBleedArtwork.value
        val prevTheme = AppSettings.playerTheme.value
        val prevCellular = AppSettings.canvasOverCellular.value
        try {
            prefsField.set(AppSettings, MemoryPrefs())
            AppSettings.disableSpotifyCanvas.value = false

            AppSettings.applyNowPlayingLayoutSettings(
                layout = NowPlayingLayout.DEFAULT,
                defaultHideVolume = false,
                vinylHideVolume = false,
                posterHideVolume = false,
                fullBleed = true,
                theme = PlayerTheme.DEFAULT,
                coverOverCellular = false,
                canvasAutoHide = false,
            )
            assertFalse(AppSettings.spotifyCanvasAutoHide.value)
            assertFalse(AppSettings.effectiveSpotifyCanvasAutoHide.value)

            AppSettings.applyNowPlayingLayoutSettings(
                layout = NowPlayingLayout.DEFAULT,
                defaultHideVolume = false,
                vinylHideVolume = false,
                posterHideVolume = false,
                fullBleed = true,
                theme = PlayerTheme.DEFAULT,
                coverOverCellular = false,
                canvasAutoHide = true,
            )
            assertTrue(AppSettings.spotifyCanvasAutoHide.value)
            assertTrue(AppSettings.effectiveSpotifyCanvasAutoHide.value)
        } finally {
            if (prevPrefs != null) prefsField.set(AppSettings, prevPrefs)
            AppSettings.nowPlayingLayout.value = prevLayout
            AppSettings.spotifyCanvasAutoHide.value = prevAutoHide
            AppSettings.effectiveSpotifyCanvasAutoHide.value = prevEffective
            AppSettings.disableSpotifyCanvas.value = prevDisable
            AppSettings.fullBleedArtwork.value = prevFullBleed
            AppSettings.playerTheme.value = prevTheme
            AppSettings.canvasOverCellular.value = prevCellular
        }
    }

    @Test
    fun `tape deck volume preference persists independently of vinyl and speaker`() {
        val prefsField = AppSettings::class.java.getDeclaredField("prefs").apply { isAccessible = true }
        val previousPrefs = runCatching { prefsField.get(AppSettings) }.getOrNull()
        val previousTapeDeck = AppSettings.hideTapeDeckVolumeBar.value
        val previousVinyl = AppSettings.hideVinylVolumeBar.value
        val previousSpeaker = AppSettings.hideSpeakerVolumeBar.value
        val previousLayout = AppSettings.nowPlayingLayout.value
        val previousDefault = AppSettings.hideVolumeBar.value
        val previousPoster = AppSettings.hidePosterVolumeBar.value
        val previousFullBleed = AppSettings.fullBleedArtwork.value
        val previousTheme = AppSettings.playerTheme.value
        val previousCellular = AppSettings.canvasOverCellular.value
        val previousAutoHide = AppSettings.spotifyCanvasAutoHide.value
        val previousEffectiveAutoHide = AppSettings.effectiveSpotifyCanvasAutoHide.value
        val prefs = MemoryPrefs()
        try {
            prefsField.set(AppSettings, prefs)
            AppSettings.applyNowPlayingLayoutSettings(
                layout = NowPlayingLayout.TAPE_DECK,
                defaultHideVolume = false,
                vinylHideVolume = false,
                posterHideVolume = false,
                fullBleed = false,
                theme = PlayerTheme.DEFAULT,
                coverOverCellular = false,
                canvasAutoHide = false,
                tapeDeckHideVolume = true,
            )
            assertTrue(AppSettings.hideTapeDeckVolumeBar.value)
            assertFalse(AppSettings.hideVinylVolumeBar.value)
            assertTrue(prefs.getBoolean("hide_tape_deck_volume_bar", false))
            assertFalse(prefs.getBoolean("hide_vinyl_volume_bar", true))

            AppSettings.applyNowPlayingLayoutSettings(
                layout = NowPlayingLayout.VINYL,
                defaultHideVolume = false,
                vinylHideVolume = true,
                posterHideVolume = false,
                fullBleed = false,
                theme = PlayerTheme.DEFAULT,
                coverOverCellular = false,
                canvasAutoHide = false,
            )
            assertTrue(AppSettings.hideTapeDeckVolumeBar.value)
            assertTrue(AppSettings.hideVinylVolumeBar.value)
            assertTrue(prefs.getBoolean("hide_tape_deck_volume_bar", false))
            assertFalse(AppSettings.hideSpeakerVolumeBar.value)

            AppSettings.applyNowPlayingLayoutSettings(
                layout = NowPlayingLayout.SPEAKER,
                defaultHideVolume = false,
                vinylHideVolume = false,
                posterHideVolume = false,
                fullBleed = false,
                theme = PlayerTheme.DEFAULT,
                coverOverCellular = false,
                canvasAutoHide = false,
                speakerHideVolume = true,
            )
            assertTrue(AppSettings.hideSpeakerVolumeBar.value)
            assertFalse(AppSettings.hideVinylVolumeBar.value)
            assertTrue(prefs.getBoolean("hide_speaker_volume_bar", false))
        } finally {
            if (previousPrefs != null) prefsField.set(AppSettings, previousPrefs)
            AppSettings.hideTapeDeckVolumeBar.value = previousTapeDeck
            AppSettings.hideVinylVolumeBar.value = previousVinyl
            AppSettings.hideSpeakerVolumeBar.value = previousSpeaker
            AppSettings.nowPlayingLayout.value = previousLayout
            AppSettings.hideVolumeBar.value = previousDefault
            AppSettings.hidePosterVolumeBar.value = previousPoster
            AppSettings.fullBleedArtwork.value = previousFullBleed
            AppSettings.playerTheme.value = previousTheme
            AppSettings.canvasOverCellular.value = previousCellular
            AppSettings.spotifyCanvasAutoHide.value = previousAutoHide
            AppSettings.effectiveSpotifyCanvasAutoHide.value = previousEffectiveAutoHide
        }
    }

    @Test
    fun `player theme persists independently per skin without mutating other skins`() {
        val prefsField = AppSettings::class.java.getDeclaredField("prefs").apply { isAccessible = true }
        val previousPrefs = runCatching { prefsField.get(AppSettings) }.getOrNull()
        val previousLayout = AppSettings.nowPlayingLayout.value
        val previousTheme = AppSettings.playerTheme.value
        val previousVinylTheme = AppSettings.vinylPlayerTheme.value
        val previousPosterTheme = AppSettings.posterPlayerTheme.value
        val previousTapeDeckTheme = AppSettings.tapeDeckPlayerTheme.value
        val previousSpeakerTheme = AppSettings.speakerPlayerTheme.value
        val previousDefault = AppSettings.hideVolumeBar.value
        val previousVinyl = AppSettings.hideVinylVolumeBar.value
        val previousPoster = AppSettings.hidePosterVolumeBar.value
        val previousFullBleed = AppSettings.fullBleedArtwork.value
        val previousCellular = AppSettings.canvasOverCellular.value
        val previousAutoHide = AppSettings.spotifyCanvasAutoHide.value
        val previousEffectiveAutoHide = AppSettings.effectiveSpotifyCanvasAutoHide.value
        val prefs = MemoryPrefs()
        try {
            prefsField.set(AppSettings, prefs)
            AppSettings.applyNowPlayingLayoutSettings(
                layout = NowPlayingLayout.VINYL,
                defaultHideVolume = false,
                vinylHideVolume = false,
                posterHideVolume = false,
                fullBleed = true,
                theme = PlayerTheme.DEFAULT,
                coverOverCellular = false,
                canvasAutoHide = false,
                vinylTheme = PlayerTheme.SIMPLE,
                posterTheme = PlayerTheme.LEGACY,
                tapeDeckTheme = PlayerTheme.DEFAULT,
                speakerTheme = PlayerTheme.SIMPLE,
            )
            assertTrue(AppSettings.nowPlayingLayout.value == NowPlayingLayout.VINYL)
            assertTrue(AppSettings.playerTheme.value == PlayerTheme.DEFAULT)
            assertTrue(AppSettings.vinylPlayerTheme.value == PlayerTheme.SIMPLE)
            assertTrue(AppSettings.posterPlayerTheme.value == PlayerTheme.LEGACY)
            assertTrue(AppSettings.tapeDeckPlayerTheme.value == PlayerTheme.DEFAULT)
            assertTrue(AppSettings.speakerPlayerTheme.value == PlayerTheme.SIMPLE)
            assertTrue(prefs.getString("player_theme", null) == PlayerTheme.DEFAULT.name)
            assertTrue(prefs.getString("vinyl_player_theme", null) == PlayerTheme.SIMPLE.name)
            assertTrue(prefs.getString("poster_player_theme", null) == PlayerTheme.LEGACY.name)
            assertTrue(prefs.getString("tape_deck_player_theme", null) == PlayerTheme.DEFAULT.name)
            assertTrue(prefs.getString("speaker_player_theme", null) == PlayerTheme.SIMPLE.name)

            // Updating only Speaker theme to SOLID leaves all other skins untouched.
            AppSettings.applyNowPlayingLayoutSettings(
                layout = NowPlayingLayout.SPEAKER,
                defaultHideVolume = false,
                vinylHideVolume = false,
                posterHideVolume = false,
                fullBleed = true,
                theme = AppSettings.playerTheme.value,
                coverOverCellular = false,
                canvasAutoHide = false,
                speakerTheme = PlayerTheme.SOLID,
            )
            assertTrue(AppSettings.playerTheme.value == PlayerTheme.DEFAULT)
            assertTrue(AppSettings.vinylPlayerTheme.value == PlayerTheme.SIMPLE)
            assertTrue(AppSettings.posterPlayerTheme.value == PlayerTheme.LEGACY)
            assertTrue(AppSettings.tapeDeckPlayerTheme.value == PlayerTheme.DEFAULT)
            assertTrue(AppSettings.speakerPlayerTheme.value == PlayerTheme.SOLID)
            assertTrue(prefs.getString("speaker_player_theme", null) == PlayerTheme.SOLID.name)
        } finally {
            if (previousPrefs != null) prefsField.set(AppSettings, previousPrefs)
            AppSettings.nowPlayingLayout.value = previousLayout
            AppSettings.playerTheme.value = previousTheme
            AppSettings.vinylPlayerTheme.value = previousVinylTheme
            AppSettings.posterPlayerTheme.value = previousPosterTheme
            AppSettings.tapeDeckPlayerTheme.value = previousTapeDeckTheme
            AppSettings.speakerPlayerTheme.value = previousSpeakerTheme
            AppSettings.hideVolumeBar.value = previousDefault
            AppSettings.hideVinylVolumeBar.value = previousVinyl
            AppSettings.hidePosterVolumeBar.value = previousPoster
            AppSettings.fullBleedArtwork.value = previousFullBleed
            AppSettings.canvasOverCellular.value = previousCellular
            AppSettings.spotifyCanvasAutoHide.value = previousAutoHide
            AppSettings.effectiveSpotifyCanvasAutoHide.value = previousEffectiveAutoHide
        }
    }

    @Test
    fun `setPlayerThemeFor persists immediately per skin and notifies visual observers`() {
        val prefsField = AppSettings::class.java.getDeclaredField("prefs").apply { isAccessible = true }
        val previousPrefs = runCatching { prefsField.get(AppSettings) }.getOrNull()
        val previousLayout = AppSettings.nowPlayingLayout.value
        val previousDefault = AppSettings.playerTheme.value
        val previousVinyl = AppSettings.vinylPlayerTheme.value
        val previousPoster = AppSettings.posterPlayerTheme.value
        val previousTapeDeck = AppSettings.tapeDeckPlayerTheme.value
        val previousSpeaker = AppSettings.speakerPlayerTheme.value
        val previousFullDisc = AppSettings.vinylLandscapeFullDisc.value
        val previousWholeReels = AppSettings.tapeDeckWholeReels.value
        val previousLevelReels = AppSettings.tapeDeckReelsLevel.value
        val previousHideDefault = AppSettings.hideVolumeBar.value
        val previousHideVinyl = AppSettings.hideVinylVolumeBar.value
        val previousHidePoster = AppSettings.hidePosterVolumeBar.value
        val previousFullBleed = AppSettings.fullBleedArtwork.value
        val previousCellular = AppSettings.canvasOverCellular.value
        val previousAutoHide = AppSettings.spotifyCanvasAutoHide.value
        val previousEffectiveAutoHide = AppSettings.effectiveSpotifyCanvasAutoHide.value
        val previousCallback = AppSettings.onVisualAppearanceChanged
        val prefs = MemoryPrefs()
        var callbackCount = 0
        try {
            prefsField.set(AppSettings, prefs)
            AppSettings.playerTheme.value = PlayerTheme.DEFAULT
            AppSettings.vinylPlayerTheme.value = PlayerTheme.SOLID
            AppSettings.posterPlayerTheme.value = PlayerTheme.SOLID
            AppSettings.tapeDeckPlayerTheme.value = PlayerTheme.SOLID
            AppSettings.speakerPlayerTheme.value = PlayerTheme.SOLID
            AppSettings.vinylLandscapeFullDisc.value = false
            AppSettings.tapeDeckWholeReels.value = true
            AppSettings.tapeDeckReelsLevel.value = false
            AppSettings.onVisualAppearanceChanged = { callbackCount++ }

            AppSettings.setPlayerThemeFor(NowPlayingLayout.VINYL, PlayerTheme.SIMPLE)
            assertTrue(AppSettings.vinylPlayerTheme.value == PlayerTheme.SIMPLE)
            assertTrue(prefs.getString("vinyl_player_theme", null) == PlayerTheme.SIMPLE.name)
            assertTrue(AppSettings.speakerPlayerTheme.value == PlayerTheme.SOLID)
            assertTrue(callbackCount == 1)

            // Idempotent repeat does not re-fire callback.
            AppSettings.setPlayerThemeFor(NowPlayingLayout.VINYL, PlayerTheme.SIMPLE)
            assertTrue(callbackCount == 1)

            AppSettings.setPlayerThemeFor(NowPlayingLayout.SPEAKER, PlayerTheme.LEGACY)
            assertTrue(AppSettings.speakerPlayerTheme.value == PlayerTheme.LEGACY)
            assertTrue(prefs.getString("speaker_player_theme", null) == PlayerTheme.LEGACY.name)
            assertTrue(callbackCount == 2)

            AppSettings.setVinylLandscapeFullDisc(true)
            AppSettings.setTapeDeckWholeReels(false)
            AppSettings.setTapeDeckReelsLevel(true)
            assertTrue(callbackCount == 5)

            AppSettings.setPlayerTheme(PlayerTheme.SIMPLE)
            assertTrue(AppSettings.playerTheme.value == PlayerTheme.SIMPLE)
            assertTrue(callbackCount == 6)

            AppSettings.applyNowPlayingLayoutSettings(
                layout = NowPlayingLayout.VINYL,
                defaultHideVolume = false,
                vinylHideVolume = false,
                posterHideVolume = false,
                fullBleed = true,
                theme = PlayerTheme.DEFAULT,
                coverOverCellular = false,
                canvasAutoHide = false,
            )
            assertTrue(callbackCount == 7)
        } finally {
            if (previousPrefs != null) prefsField.set(AppSettings, previousPrefs)
            AppSettings.onVisualAppearanceChanged = previousCallback
            AppSettings.nowPlayingLayout.value = previousLayout
            AppSettings.playerTheme.value = previousDefault
            AppSettings.vinylPlayerTheme.value = previousVinyl
            AppSettings.posterPlayerTheme.value = previousPoster
            AppSettings.tapeDeckPlayerTheme.value = previousTapeDeck
            AppSettings.speakerPlayerTheme.value = previousSpeaker
            AppSettings.vinylLandscapeFullDisc.value = previousFullDisc
            AppSettings.tapeDeckWholeReels.value = previousWholeReels
            AppSettings.tapeDeckReelsLevel.value = previousLevelReels
            AppSettings.hideVolumeBar.value = previousHideDefault
            AppSettings.hideVinylVolumeBar.value = previousHideVinyl
            AppSettings.hidePosterVolumeBar.value = previousHidePoster
            AppSettings.fullBleedArtwork.value = previousFullBleed
            AppSettings.canvasOverCellular.value = previousCellular
            AppSettings.spotifyCanvasAutoHide.value = previousAutoHide
            AppSettings.effectiveSpotifyCanvasAutoHide.value = previousEffectiveAutoHide
        }
    }
}
