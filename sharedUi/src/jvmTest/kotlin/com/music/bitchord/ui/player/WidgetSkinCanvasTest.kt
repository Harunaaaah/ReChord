package com.music.bitchord.ui.player

import androidx.compose.ui.graphics.Color
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.PlayerTheme
import com.music.bitchord.data.settings.ReelCover
import com.music.bitchord.data.settings.ReelFinish
import com.music.bitchord.data.settings.SpeakerAppearance
import com.music.bitchord.data.settings.SpeakerConeFinish
import com.music.bitchord.data.settings.TapeColor
import com.music.bitchord.data.settings.TapeDeckAppearance
import com.music.bitchord.data.settings.VinylAppearance
import com.music.bitchord.data.settings.VinylFinish
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSkinCanvasTest {

    private fun baseSpec(
        skin: NowPlayingLayout = NowPlayingLayout.VINYL,
        form: WidgetSkinForm = WidgetSkinForm.WIDE,
        isPlaying: Boolean = true,
        isRtl: Boolean = false,
        accentArgb: Int = 0xFFA78BFA.toInt(),
        isMonochrome: Boolean = false,
        playerTheme: PlayerTheme = PlayerTheme.SOLID,
        vinylFullDisc: Boolean = false,
        tapeWholeReels: Boolean = true,
        tapeLevelReels: Boolean = false,
        vinyl: VinylAppearance = VinylAppearance(),
        tape: TapeDeckAppearance = TapeDeckAppearance(),
        speaker: SpeakerAppearance = SpeakerAppearance(),
    ) = WidgetSkinSpec(
        skin = skin,
        form = form,
        widthPx = 600,
        heightPx = 280,
        bandPx = 140,
        density = 2.5f,
        isPlaying = isPlaying,
        isRtl = isRtl,
        accentArgb = accentArgb,
        isMonochrome = isMonochrome,
        playerTheme = playerTheme,
        vinylLandscapeFullDisc = vinylFullDisc,
        tapeDeckWholeReels = tapeWholeReels,
        tapeDeckReelsLevel = tapeLevelReels,
        vinylAppearance = vinyl,
        tapeDeckAppearance = tape,
        speakerAppearance = speaker,
    )

    @Test
    fun `split wide layout is used for Vinyl Poster and Speaker only`() {
        assertTrue(WidgetSkinCanvas.usesSplitWideLayout(NowPlayingLayout.VINYL))
        assertTrue(WidgetSkinCanvas.usesSplitWideLayout(NowPlayingLayout.POSTER))
        assertTrue(WidgetSkinCanvas.usesSplitWideLayout(NowPlayingLayout.SPEAKER))
        assertFalse(WidgetSkinCanvas.usesSplitWideLayout(NowPlayingLayout.DEFAULT))
        assertFalse(WidgetSkinCanvas.usesSplitWideLayout(NowPlayingLayout.TAPE_DECK))
    }

    @Test
    fun `cache keys stay distinct across skins forms play state rtl and accents`() {
        val skinKeys = NowPlayingLayout.entries.map { baseSpec(skin = it).cacheKey("cover1") }.toSet()
        assertEquals(NowPlayingLayout.entries.size, skinKeys.size)

        val formKeys = WidgetSkinForm.entries.map { baseSpec(form = it).cacheKey("cover1") }.toSet()
        assertEquals(WidgetSkinForm.entries.size, formKeys.size)

        // State-sensitive skins (tonearm, optical sensor, speaker glow) must invalidate on play/pause.
        for (skin in listOf(NowPlayingLayout.VINYL, NowPlayingLayout.TAPE_DECK, NowPlayingLayout.SPEAKER)) {
            assertNotEquals(
                baseSpec(skin = skin, isPlaying = true).cacheKey("cover1"),
                baseSpec(skin = skin, isPlaying = false).cacheKey("cover1"),
            )
        }

        // RTL & Monochrome / accent changes must never collide in cache.
        assertNotEquals(
            baseSpec(isRtl = false).cacheKey("cover1"),
            baseSpec(isRtl = true).cacheKey("cover1"),
        )
        assertNotEquals(
            baseSpec(isMonochrome = false).cacheKey("cover1"),
            baseSpec(isMonochrome = true).cacheKey("cover1"),
        )
        assertNotEquals(
            baseSpec(accentArgb = 0xFFF59E0B.toInt()).cacheKey("cover1"),
            baseSpec(accentArgb = 0xFF10B981.toInt()).cacheKey("cover1"),
        )
    }

    @Test
    fun `cache keys reflect custom Vinyl Tape Deck and Speaker finishes`() {
        assertNotEquals(
            baseSpec(skin = NowPlayingLayout.VINYL, vinyl = VinylAppearance(finish = VinylFinish.PLAIN)).cacheKey("a"),
            baseSpec(skin = NowPlayingLayout.VINYL, vinyl = VinylAppearance(finish = VinylFinish.GOLD_RECORD)).cacheKey("a"),
        )
        assertNotEquals(
            baseSpec(
                skin = NowPlayingLayout.TAPE_DECK,
                tape = TapeDeckAppearance(finish = ReelFinish.ALUMINUM, tape = TapeColor.BROWN, cover = ReelCover.CENTER),
            ).cacheKey("a"),
            baseSpec(
                skin = NowPlayingLayout.TAPE_DECK,
                tape = TapeDeckAppearance(finish = ReelFinish.GOLD, tape = TapeColor.BLACK, cover = ReelCover.WHOLE_REEL),
            ).cacheKey("a"),
        )
        assertNotEquals(
            baseSpec(
                skin = NowPlayingLayout.SPEAKER,
                speaker = SpeakerAppearance(finish = SpeakerConeFinish.PAPER),
            ).cacheKey("a"),
            baseSpec(
                skin = NowPlayingLayout.SPEAKER,
                speaker = SpeakerAppearance(finish = SpeakerConeFinish.ALUMINUM),
            ).cacheKey("a"),
        )
    }

    @Test
    fun `cache keys distinguish all four PlayerThemes and framing toggles`() {
        val themeKeys = PlayerTheme.entries
            .map { baseSpec(skin = NowPlayingLayout.VINYL, playerTheme = it).cacheKey("cover") }
            .toSet()
        assertEquals(PlayerTheme.entries.size, themeKeys.size)

        // Close-up vs whole framing must never collide for Vinyl, Speaker, or Tape Deck.
        assertNotEquals(
            baseSpec(skin = NowPlayingLayout.VINYL, vinylFullDisc = false).cacheKey("cover"),
            baseSpec(skin = NowPlayingLayout.VINYL, vinylFullDisc = true).cacheKey("cover"),
        )
        assertNotEquals(
            baseSpec(skin = NowPlayingLayout.SPEAKER, speaker = SpeakerAppearance(fullSpeaker = false)).cacheKey("cover"),
            baseSpec(skin = NowPlayingLayout.SPEAKER, speaker = SpeakerAppearance(fullSpeaker = true)).cacheKey("cover"),
        )
        assertNotEquals(
            baseSpec(skin = NowPlayingLayout.TAPE_DECK, tapeWholeReels = true, tapeLevelReels = false).cacheKey("cover"),
            baseSpec(skin = NowPlayingLayout.TAPE_DECK, tapeWholeReels = false, tapeLevelReels = false).cacheKey("cover"),
        )
        assertNotEquals(
            baseSpec(skin = NowPlayingLayout.TAPE_DECK, tapeWholeReels = true, tapeLevelReels = false).cacheKey("cover"),
            baseSpec(skin = NowPlayingLayout.TAPE_DECK, tapeWholeReels = true, tapeLevelReels = true).cacheKey("cover"),
        )
    }

    @Test
    fun `deterministicSpinAngle is bounded and shifts on play state and track change`() {
        val pausedA = WidgetSkinCanvas.deterministicSpinAngle("track-a", isPlaying = false, salt = 1)
        val playingA = WidgetSkinCanvas.deterministicSpinAngle("track-a", isPlaying = true, salt = 1)
        val pausedB = WidgetSkinCanvas.deterministicSpinAngle("track-b", isPlaying = false, salt = 1)

        assertTrue(pausedA in 0f..<360f)
        assertTrue(playingA in 0f..<360f)
        assertTrue(pausedB in 0f..<360f)
        assertEquals(pausedA, WidgetSkinCanvas.deterministicSpinAngle("track-a", isPlaying = false, salt = 1), 0.001f)
        assertNotEquals(pausedA, playingA, 0.5f)
        assertNotEquals(pausedA, pausedB, 0.5f)
    }

    @Test
    fun `palette resolution respects monochrome neutrality and fallback accent`() {
        val mono = WidgetSkinCanvas.resolvePaletteColor(
            cover = null,
            fallbackAccentArgb = 0xFFF59E0B.toInt(),
            isMonochrome = true,
        )
        assertEquals(Color(0xFFB8BDC8), mono)

        val fallback = WidgetSkinCanvas.resolvePaletteColor(
            cover = null,
            fallbackAccentArgb = 0xFFF59E0B.toInt(),
            isMonochrome = false,
        )
        assertEquals(Color(0xFFF59E0B.toInt()), fallback)
    }

    @Test
    fun `cache keys are deterministic and distinct across every skin form play state and rtl`() {
        val seen = HashSet<String>()
        for (skin in NowPlayingLayout.entries) {
            for (form in WidgetSkinForm.entries) {
                val (w, h) = when (form) {
                    WidgetSkinForm.COMPACT -> 160 to 160
                    WidgetSkinForm.WIDE -> 320 to 140
                    WidgetSkinForm.LARGE -> 480 to 480
                    WidgetSkinForm.PILL_BODY -> 320 to 84
                    WidgetSkinForm.PILL_BADGE -> 84 to 84
                }
                for (rtl in listOf(false, true)) {
                    val spec = baseSpec(
                        skin = skin,
                        form = form,
                        isPlaying = true,
                        isRtl = rtl,
                    ).copy(widthPx = w, heightPx = h, bandPx = if (form == WidgetSkinForm.COMPACT) 64 else 58)
                    val key = spec.cacheKey("test-art")
                    assertTrue("Duplicate cache key: $key", seen.add(key))
                    assertEquals(key, spec.cacheKey("test-art"))
                }
            }
        }
        assertEquals(NowPlayingLayout.entries.size * WidgetSkinForm.entries.size * 2, seen.size)
    }
}
