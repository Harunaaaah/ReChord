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
            baseSpec(skin = NowPlayingLayout.SPEAKER, vinylFullDisc = false).cacheKey("cover"),
            baseSpec(skin = NowPlayingLayout.SPEAKER, vinylFullDisc = true).cacheKey("cover"),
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
    fun `close-up Speaker geometry fills vertical cards cleanly without dead right half or cover clipping`() {
        val footprints = listOf(
            Triple(110f, 110f, 66f), // 2×2 compact 4-col phone
            Triple(175f, 224f, 66f), // 2×2 tall Pixel Launcher
            Triple(260f, 220f, 110f), // 3×2 large
            Triple(355f, 336f, 110f), // 4×3 large
            Triple(355f, 448f, 110f), // 4×4 large
            Triple(480f, 340f, 110f), // 4×3 wide tablet large
            Triple(480f, 300f, 110f), // extreme 1.6 aspect wide large
        )
        for ((w, h, band) in footprints) {
            val ltr = WidgetSkinCanvas.resolveWidgetCloseUpSpeakerGeometry(w, h, band, wideSplit = false, isRtl = false)
            val rtl = WidgetSkinCanvas.resolveWidgetCloseUpSpeakerGeometry(w, h, band, wideSplit = false, isRtl = true)

            // Hero presence: outer frame sweeps >= 78% and <= 92% across card width (no dead right half).
            val rightFraction = (ltr.center.x + ltr.radius) / w
            assertTrue("Expected right edge >= 0.78 on ${w}x$h, got $rightFraction", rightFraction >= 0.78f)
            assertTrue("Expected right edge <= 0.92 on ${w}x$h, got $rightFraction", rightFraction <= 0.92f)

            // Close-up framing: outer frame crops past Start edge while cover screen stays 100% inside bounds
            // and strictly above the bottom transport band.
            assertTrue("Expected Start-edge crop on ${w}x$h", ltr.center.x - ltr.radius < 0f)
            assertTrue("Cover left clipped on ${w}x$h", ltr.center.x - ltr.capRadius > 0f)
            assertTrue("Cover top clipped on ${w}x$h", ltr.center.y - ltr.capRadius > 0f)
            assertTrue(
                "Cover overlaps bottom transport band on ${w}x$h (bottom=${ltr.center.y + ltr.capRadius}, bandTop=${h - band})",
                ltr.center.y + ltr.capRadius <= (h - band) + 0.01f,
            )

            // Exact RTL mirror symmetry.
            assertEquals(w - ltr.center.x, rtl.center.x, 0.01f)
            assertEquals(ltr.center.y, rtl.center.y, 0.01f)
            assertEquals(ltr.radius, rtl.radius, 0.01f)
        }

        // Short 2×1 compact stays Start-cropped with cover cleanly above band.
        val shortCompact = WidgetSkinCanvas.resolveWidgetCloseUpSpeakerGeometry(110f, 56f, 40f, wideSplit = false, isRtl = false)
        assertTrue(shortCompact.center.x - shortCompact.radius < 0f)
        assertTrue(shortCompact.center.x - shortCompact.capRadius > 0f)
        assertTrue(shortCompact.center.y + shortCompact.capRadius <= 16.01f)
    }

    @Test
    fun `whole mode routing matches Now Playing Speaker and Vinyl landscape toggle semantics`() {
        // Speaker: fullSpeaker enables whole everywhere; landscapeFullDisc only affects WIDE (4×2).
        assertFalse(WidgetSkinCanvas.resolveSpeakerWholeMode(WidgetSkinForm.WIDE, fullSpeaker = false, landscapeFullDisc = false))
        assertTrue(WidgetSkinCanvas.resolveSpeakerWholeMode(WidgetSkinForm.WIDE, fullSpeaker = false, landscapeFullDisc = true))
        assertFalse(WidgetSkinCanvas.resolveSpeakerWholeMode(WidgetSkinForm.LARGE, fullSpeaker = false, landscapeFullDisc = true))
        assertFalse(WidgetSkinCanvas.resolveSpeakerWholeMode(WidgetSkinForm.COMPACT, fullSpeaker = false, landscapeFullDisc = true))
        assertTrue(WidgetSkinCanvas.resolveSpeakerWholeMode(WidgetSkinForm.LARGE, fullSpeaker = true, landscapeFullDisc = false))
        assertTrue(WidgetSkinCanvas.resolveSpeakerWholeMode(WidgetSkinForm.COMPACT, fullSpeaker = true, landscapeFullDisc = false))

        // Vinyl: landscapeFullDisc only affects WIDE (4×2); COMPACT/LARGE stay close-up.
        assertFalse(WidgetSkinCanvas.resolveVinylWholeMode(WidgetSkinForm.WIDE, landscapeFullDisc = false))
        assertTrue(WidgetSkinCanvas.resolveVinylWholeMode(WidgetSkinForm.WIDE, landscapeFullDisc = true))
        assertFalse(WidgetSkinCanvas.resolveVinylWholeMode(WidgetSkinForm.LARGE, landscapeFullDisc = true))
        assertFalse(WidgetSkinCanvas.resolveVinylWholeMode(WidgetSkinForm.COMPACT, landscapeFullDisc = true))

        // Static Aura backdrop does not force play/pause cache invalidation on Poster or Standard.
        assertEquals(
            baseSpec(skin = NowPlayingLayout.POSTER, playerTheme = PlayerTheme.LEGACY, isPlaying = true).cacheKey("cover"),
            baseSpec(skin = NowPlayingLayout.POSTER, playerTheme = PlayerTheme.LEGACY, isPlaying = false).cacheKey("cover"),
        )
        assertEquals(
            baseSpec(skin = NowPlayingLayout.DEFAULT, playerTheme = PlayerTheme.LEGACY, isPlaying = true).cacheKey("cover"),
            baseSpec(skin = NowPlayingLayout.DEFAULT, playerTheme = PlayerTheme.LEGACY, isPlaying = false).cacheKey("cover"),
        )
    }

    @Test
    fun `close-up Speaker 4x2 wide split keeps cover art unclipped and frame inside Start stage`() {
        val wideSizes = listOf(
            250f to 110f, // 4×2 compact 4-col phone
            355f to 224f, // 4×2 tall Pixel Launcher
            480f to 200f, // 4×2 tablet
        )
        for ((w, h) in wideSizes) {
            val ltr = WidgetSkinCanvas.resolveWidgetCloseUpSpeakerGeometry(w, h, bandPx = 0f, wideSplit = true, isRtl = false)
            val rtl = WidgetSkinCanvas.resolveWidgetCloseUpSpeakerGeometry(w, h, bandPx = 0f, wideSplit = true, isRtl = true)

            assertTrue("Cover left clipped in wide split ${w}x$h", ltr.center.x - ltr.capRadius > 0f)
            assertTrue(
                "Outer frame overflows wide stage on ${w}x$h",
                ltr.center.x + ltr.radius <= ltr.stageWidth + 0.01f,
            )
            assertTrue("Expected Start-edge crop in wide split ${w}x$h", ltr.center.x - ltr.radius < 0f)

            assertEquals(w - ltr.center.x, rtl.center.x, 0.01f)
            assertEquals(ltr.center.y, rtl.center.y, 0.01f)
            assertEquals(ltr.radius, rtl.radius, 0.01f)
        }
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
