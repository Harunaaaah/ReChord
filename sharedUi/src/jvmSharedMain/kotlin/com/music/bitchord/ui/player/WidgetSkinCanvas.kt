package com.music.bitchord.ui.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.music.bitchord.data.settings.GraphicsEffects
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.data.settings.ReelCover
import com.music.bitchord.data.settings.SpeakerAppearance
import com.music.bitchord.data.settings.TapeDeckAppearance
import com.music.bitchord.data.settings.VinylAppearance
import com.music.bitchord.data.settings.VinylFinish
import com.music.bitchord.ui.player.layouts.poster.PosterArc
import com.music.bitchord.ui.player.layouts.poster.PosterSidewaysArc
import com.music.bitchord.ui.player.layouts.poster.addPosterMask
import com.music.bitchord.ui.player.layouts.poster.addPosterSidewaysMask
import com.music.bitchord.ui.player.layouts.speaker.BezelLight
import com.music.bitchord.ui.player.layouts.speaker.ConeTexture
import com.music.bitchord.ui.player.layouts.speaker.SpeakerGeometry
import com.music.bitchord.ui.player.layouts.speaker.SpeakerGrain
import com.music.bitchord.ui.player.layouts.speaker.SurroundLight
import com.music.bitchord.ui.player.layouts.speaker.drawScreenBezel
import com.music.bitchord.ui.player.layouts.speaker.drawSpeakerCone
import com.music.bitchord.ui.player.layouts.speaker.drawSpeakerFrame
import com.music.bitchord.ui.player.layouts.speaker.drawSpeakerSurround
import com.music.bitchord.ui.player.layouts.speaker.speakerColors
import com.music.bitchord.ui.player.layouts.tapedeck.DeckArt
import com.music.bitchord.ui.player.layouts.tapedeck.REEL_HUB_FRACTION
import com.music.bitchord.ui.player.layouts.tapedeck.ReelArt
import com.music.bitchord.ui.player.layouts.tapedeck.ReelsGeometry
import com.music.bitchord.ui.player.layouts.tapedeck.drawDeck
import com.music.bitchord.ui.player.layouts.tapedeck.drawHubFittings
import com.music.bitchord.ui.player.layouts.tapedeck.drawReelBase
import com.music.bitchord.ui.player.layouts.tapedeck.drawReelFront
import com.music.bitchord.ui.player.layouts.tapedeck.drawTape
import com.music.bitchord.ui.player.layouts.tapedeck.reelColors
import com.music.bitchord.ui.player.layouts.tapedeck.woundTape
import com.music.bitchord.ui.player.layouts.vinyl.buildGrooveOverlayCache
import com.music.bitchord.ui.player.layouts.vinyl.buildVinylWaxCache
import com.music.bitchord.ui.player.layouts.vinyl.drawArm
import com.music.bitchord.ui.player.layouts.vinyl.drawGrooveOverlay
import com.music.bitchord.ui.player.layouts.vinyl.drawVinylWax
import com.music.bitchord.ui.player.layouts.vinyl.resolveVinylColors
import com.music.bitchord.ui.theme.artworkPlayerAccent
import kotlin.math.min
import kotlin.math.roundToInt

/** Surface shape a home-screen widget asks [WidgetSkinCanvas] to compose. */
enum class WidgetSkinForm {
    /** 2×2 (or < 215dp) square widget: skin stage above a stacked title + transport band. */
    COMPACT,

    /** 4×2 (or >= 215dp) wide widget: split layout for Vinyl/Poster/Speaker, full-deck for Tape Deck. */
    WIDE,

    /** 4×1 capsule body background. */
    PILL_BODY,

    /** 4×1 circular artwork badge on the capsule's start edge. */
    PILL_BADGE,
}

/** Everything needed to deterministically render and cache one widget skin bitmap. */
data class WidgetSkinSpec(
    val skin: NowPlayingLayout,
    val form: WidgetSkinForm,
    val widthPx: Int,
    val heightPx: Int,
    val bandPx: Int,
    val density: Float,
    val isPlaying: Boolean,
    val isRtl: Boolean,
    val accentArgb: Int,
    val isMonochrome: Boolean,
    val vinylAppearance: VinylAppearance = VinylAppearance(),
    val tapeDeckAppearance: TapeDeckAppearance = TapeDeckAppearance(),
    val speakerAppearance: SpeakerAppearance = SpeakerAppearance(),
) {
    /** Unique cache key covering every visual input that affects the rendered bitmap. */
    fun cacheKey(artKey: String): String {
        val appearanceTag = when (skin) {
            NowPlayingLayout.VINYL ->
                "${vinylAppearance.colorMode.ordinal}:${vinylAppearance.finish.ordinal}:${vinylAppearance.customColor}:${vinylAppearance.secondaryColor ?: "n"}"
            NowPlayingLayout.TAPE_DECK ->
                "${tapeDeckAppearance.finish.ordinal}:${tapeDeckAppearance.colorMode.ordinal}:${tapeDeckAppearance.customColor}:${tapeDeckAppearance.tape.ordinal}:${tapeDeckAppearance.cover.ordinal}"
            NowPlayingLayout.SPEAKER ->
                "${speakerAppearance.finish.ordinal}:${speakerAppearance.colorMode.ordinal}:${speakerAppearance.customColor}"
            NowPlayingLayout.POSTER,
            NowPlayingLayout.DEFAULT,
            -> "base"
        }
        val stateSensitive = skin == NowPlayingLayout.VINYL ||
            skin == NowPlayingLayout.TAPE_DECK ||
            skin == NowPlayingLayout.SPEAKER
        val playTag = if (stateSensitive && isPlaying) "1" else "0"
        val rtlTag = if (isRtl) "r" else "l"
        val monoTag = if (isMonochrome) "m" else accentArgb.toString(16)
        return "wskin|${skin.ordinal}|${form.ordinal}|$artKey|${widthPx}x${heightPx}|$bandPx|$playTag|$rtlTag|$monoTag|$appearanceTag"
    }
}

/**
 * Headless offscreen widget renderer reusing the exact same Compose [DrawScope] skin code
 * as Now Playing (Vinyl wax/tonearm, Poster curved rim, Tape Deck open reels/head/sensor,
 * and Speaker cast-metal driver/14-ridge cone/glass bezel).
 *
 * Lives directly in `ui.player` (outside `layouts/common`) so [LayoutIsolationTest] stays green
 * and zero artwork geometry is duplicated in Android XML or custom Canvas code.
 */
object WidgetSkinCanvas {

    /**
     * Wide skins that place the iconic visual stage on the Start ~44% and the title/artist/controls
     * on the End ~56% (`widget_media_wide_split.xml`), leaving the artwork unobstructed.
     */
    fun usesSplitWideLayout(skin: NowPlayingLayout): Boolean = when (skin) {
        NowPlayingLayout.VINYL,
        NowPlayingLayout.POSTER,
        NowPlayingLayout.SPEAKER,
        -> true
        NowPlayingLayout.DEFAULT,
        NowPlayingLayout.TAPE_DECK,
        -> false
    }

    /**
     * Resolves the album-driven highlight color for a widget skin, falling back to the user's
     * active accent (or neutral light silver in Monochrome) when no artwork is available.
     */
    fun resolvePaletteColor(
        cover: ImageBitmap?,
        fallbackAccentArgb: Int,
        isMonochrome: Boolean,
    ): Color {
        if (isMonochrome) return Color(0xFFB8BDC8)
        val fromCover = cover?.let { runCatching { artworkPlayerAccent(it) }.getOrNull() }
        if (fromCover != null && fromCover != Color.Unspecified) return fromCover
        return Color(fallbackAccentArgb)
    }

    /**
     * Renders the requested [spec] headlessly onto a fresh [ImageBitmap] (ARGB_8888).
     * Safe to invoke from background threads (`Dispatchers.Default`); requires no Activity.
     */
    fun render(spec: WidgetSkinSpec, cover: ImageBitmap?, artKey: String): ImageBitmap {
        val w = spec.widthPx.coerceAtLeast(1)
        val h = spec.heightPx.coerceAtLeast(1)
        val bitmap = ImageBitmap(w, h)
        val canvas = ComposeCanvas(bitmap)
        val palette = resolvePaletteColor(cover, spec.accentArgb, spec.isMonochrome)
        val accent = if (spec.isMonochrome) Color(0xFFD2D6DE) else palette
        val layoutDir = if (spec.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
        val safeDensity = spec.density.coerceIn(1f, 5f)
        CanvasDrawScope().draw(
            density = Density(safeDensity),
            layoutDirection = layoutDir,
            canvas = canvas,
            size = Size(w.toFloat(), h.toFloat()),
        ) {
            when (spec.skin) {
                NowPlayingLayout.VINYL -> drawVinylSkin(spec, cover, artKey, palette, accent)
                NowPlayingLayout.POSTER -> drawPosterSkin(spec, cover, palette, accent)
                NowPlayingLayout.TAPE_DECK -> drawTapeDeckSkin(spec, cover, palette, accent)
                NowPlayingLayout.SPEAKER -> drawSpeakerSkin(spec, cover, palette, accent)
                NowPlayingLayout.DEFAULT -> drawStandardFallback(spec, cover, palette, accent)
            }
        }
        return bitmap
    }

    // ---- Vinyl ----

    private fun DrawScope.drawVinylSkin(
        spec: WidgetSkinSpec,
        cover: ImageBitmap?,
        artKey: String,
        palette: Color,
        accent: Color,
    ) {
        val w = size.width
        val h = size.height
        val d = spec.density.coerceAtLeast(1f)
        when (spec.form) {
            WidgetSkinForm.PILL_BADGE -> {
                val r = min(w, h) * 0.495f
                val c = Offset(w / 2f, h / 2f)
                drawVinylRecord(
                    center = c,
                    radius = r,
                    spec = spec,
                    cover = cover,
                    artKey = artKey,
                    palette = palette,
                    labelFraction = 0.44f,
                    detailed = false,
                )
            }
            WidgetSkinForm.PILL_BODY -> {
                drawStudioBackdrop(palette, accent, tintAmount = 0.24f, isMonochrome = spec.isMonochrome)
                // Subtle diagonal turntable plinth sheen across the capsule.
                drawRect(
                    Brush.linearGradient(
                        0f to Color.White.copy(alpha = 0.08f),
                        0.45f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.34f),
                        start = Offset.Zero,
                        end = Offset(w, h),
                    ),
                )
                drawCapsuleRimHighlight(accent, d, spec.isMonochrome)
            }
            WidgetSkinForm.WIDE -> {
                drawStudioBackdrop(palette, accent, tintAmount = 0.22f, isMonochrome = spec.isMonochrome)
                val discR = min(h * 0.43f, w * 0.205f).coerceAtLeast(8f)
                val cx = if (spec.isRtl) w * 0.765f else w * 0.235f
                val cy = h * 0.50f
                val center = Offset(cx, cy)
                drawCircle(
                    Brush.radialGradient(
                        0.72f to Color.Black.copy(alpha = 0.55f),
                        1f to Color.Transparent,
                        center = center + Offset(0f, discR * 0.06f),
                        radius = discR * 1.18f,
                    ),
                    radius = discR * 1.18f,
                    center = center + Offset(0f, discR * 0.06f),
                )
                drawVinylRecord(
                    center = center,
                    radius = discR,
                    spec = spec,
                    cover = cover,
                    artKey = artKey,
                    palette = palette,
                    labelFraction = 0.37f,
                    detailed = true,
                )
                // Brushed gimbal & real VinylTonearm positioned at the inner upper corner of the plinth stage.
                drawWidgetTonearm(
                    discCenter = center,
                    discRadius = discR,
                    isPlaying = spec.isPlaying,
                    isRtl = spec.isRtl,
                    compact = false,
                )
                drawTopSpecularSheen(d)
            }
            WidgetSkinForm.COMPACT -> {
                drawStudioBackdrop(palette, accent, tintAmount = 0.22f, isMonochrome = spec.isMonochrome)
                val stageH = (h - spec.bandPx * 0.86f).coerceAtLeast(h * 0.48f)
                val discR = min(w * 0.36f, stageH * 0.46f).coerceAtLeast(8f)
                val center = Offset(w * 0.50f, stageH * 0.52f)
                drawCircle(
                    Brush.radialGradient(
                        0.72f to Color.Black.copy(alpha = 0.52f),
                        1f to Color.Transparent,
                        center = center + Offset(0f, discR * 0.06f),
                        radius = discR * 1.16f,
                    ),
                    radius = discR * 1.16f,
                    center = center + Offset(0f, discR * 0.06f),
                )
                drawVinylRecord(
                    center = center,
                    radius = discR,
                    spec = spec,
                    cover = cover,
                    artKey = artKey,
                    palette = palette,
                    labelFraction = 0.39f,
                    detailed = true,
                )
                drawWidgetTonearm(
                    discCenter = center,
                    discRadius = discR,
                    isPlaying = spec.isPlaying,
                    isRtl = spec.isRtl,
                    compact = true,
                )
                drawBottomLegibilityScrim(spec.bandPx.toFloat(), strength = 0.84f)
                drawTopSpecularSheen(d)
            }
        }
    }

    private fun DrawScope.drawVinylRecord(
        center: Offset,
        radius: Float,
        spec: WidgetSkinSpec,
        cover: ImageBitmap?,
        artKey: String,
        palette: Color,
        labelFraction: Float,
        detailed: Boolean,
    ) {
        val style = spec.vinylAppearance
        val colors = resolveVinylColors(style, palette)
        val pictureCover = style.finish == VinylFinish.PICTURE_DISC && cover != null
        val discClip = Path().apply { addOval(Rect(center, radius)) }
        val waxCache = buildVinylWaxCache(
            finish = style.finish,
            seedKey = artKey,
            r = radius,
            center = center,
            base = colors.base,
            tint = colors.tint,
            darkTint = colors.darkTint,
            accent = colors.accent,
        )
        val grooves = buildGrooveOverlayCache(
            center = center,
            radius = radius,
            finePeriodPx = (radius / 38f).coerceAtLeast(1.8f),
            bandWidthPx = (radius / 26f).coerceAtLeast(1.5f),
            detailed = detailed,
        )
        clipPath(discClip) {
            if (pictureCover && cover != null) {
                drawCroppedCover(cover, Rect(center, radius))
            }
            drawVinylWax(
                finish = style.finish,
                r = radius,
                center = center,
                base = colors.base,
                tint = colors.tint,
                darkTint = colors.darkTint,
                accent = colors.accent,
                hasArtwork = cover != null,
                cache = waxCache,
            )
            drawGrooveOverlay(
                c = center,
                r = radius,
                pictureCover = pictureCover,
                cache = grooves,
                gapStrokePx = (radius * 0.008f).coerceAtLeast(0.75f),
                sheenStrokePx = (radius * 0.011f).coerceAtLeast(1f),
            )
        }
        val labelR = radius * labelFraction
        if (!pictureCover) {
            val labelRect = Rect(center, labelR)
            val labelClip = Path().apply { addOval(labelRect) }
            clipPath(labelClip) {
                if (cover != null) {
                    drawCroppedCover(cover, labelRect)
                } else {
                    drawCircle(
                        Brush.radialGradient(
                            0f to lerp(palette, Color.White, 0.16f),
                            1f to lerp(palette, Color.Black, 0.55f),
                            center = center,
                            radius = labelR,
                        ),
                        radius = labelR,
                        center = center,
                    )
                }
            }
            drawCircle(Color.Black.copy(alpha = 0.45f), labelR, center, style = Stroke((radius * 0.014f).coerceAtLeast(1f)))
        }
        // Machined metallic center spindle.
        val spindleR = (radius * 0.068f).coerceAtLeast(2.2f)
        drawCircle(Color.Black.copy(alpha = 0.65f), spindleR * 1.45f, center)
        drawCircle(
            Brush.linearGradient(
                listOf(Color(0xFFF3F6FA), Color(0xFF8B929E)),
                start = center - Offset(spindleR, spindleR),
                end = center + Offset(spindleR, spindleR),
            ),
            radius = spindleR,
            center = center,
        )
        drawCircle(Color(0xFF14151A), spindleR * 0.34f, center)
    }

    private fun DrawScope.drawWidgetTonearm(
        discCenter: Offset,
        discRadius: Float,
        isPlaying: Boolean,
        isRtl: Boolean,
        compact: Boolean,
    ) {
        val u = discRadius * 1.55f
        val pivotDx = if (compact) discRadius * 0.84f else discRadius * 0.78f
        val pivotX = if (isRtl) discCenter.x - pivotDx else discCenter.x + pivotDx
        val pivotY = (discCenter.y - discRadius * 0.80f).coerceAtLeast(discRadius * 0.18f)
        val pivot = Offset(pivotX, pivotY)
        val reach = discRadius * 1.12f
        // Base gimbal housing.
        drawCircle(Color.Black.copy(alpha = 0.42f), u * 0.068f, pivot + Offset(0f, u * 0.012f))
        drawCircle(Color(0xFF2B2E36), u * 0.062f, pivot)
        drawCircle(Color(0xFF8B929E), u * 0.044f, pivot)
        drawCircle(Color(0xFFE5EAF2), u * 0.028f, pivot)

        // Resting on outer vinyl groove when playing; lifted & parked outside the edge when paused.
        val swing = if (isPlaying) 114f else 90f
        val liftShift = if (isPlaying) u * 0.012f else u * 0.024f
        val drawRotated: DrawScope.() -> Unit = {
            rotate(swing, pivot) {
                translate(liftShift, liftShift * 1.25f) {
                    drawArm(pivot, reach, u, Color.Black.copy(alpha = 0.28f))
                }
                val s = if (isPlaying) 1f else 1.02f
                scale(s, s, pivot) {
                    drawArm(pivot, reach, u, null)
                }
            }
        }
        if (isRtl) {
            withTransform({ scale(-1f, 1f, pivot = pivot) }) { drawRotated() }
        } else {
            drawRotated()
        }
    }

    // ---- Poster ----

    private fun DrawScope.drawPosterSkin(
        spec: WidgetSkinSpec,
        cover: ImageBitmap?,
        palette: Color,
        accent: Color,
    ) {
        val w = size.width
        val h = size.height
        val d = spec.density.coerceAtLeast(1f)
        val rimInk = lerp(accent, Color.White, 0.34f)
        when (spec.form) {
            WidgetSkinForm.PILL_BADGE -> {
                val rect = Rect(Offset.Zero, size)
                val clip = Path().apply { addOval(rect) }
                clipPath(clip) {
                    if (cover != null) {
                        drawCroppedCover(cover, rect)
                    } else {
                        drawStudioBackdrop(palette, accent, tintAmount = 0.35f, isMonochrome = spec.isMonochrome)
                    }
                }
                drawCircle(
                    rimInk.copy(alpha = 0.85f),
                    radius = min(w, h) / 2f - d,
                    center = Offset(w / 2f, h / 2f),
                    style = Stroke(2f * d),
                )
            }
            WidgetSkinForm.PILL_BODY -> {
                drawPosterCardBackdrop(palette, spec.isMonochrome)
                val gutter = w * 0.64f
                val coverSize = Size((w - gutter).coerceAtLeast(1f), h)
                val mask = Path().apply { addPosterSidewaysMask(size, gutter) }
                val arc = PosterSidewaysArc(coverSize, outward = 0f, verticalInset = 0f)
                drawPosterClippedSideways(mask, arc.path, cover, Rect(0f, 0f, coverSize.width, h), rimInk, d, spec.isRtl)
                drawRect(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.28f),
                        0.45f to Color.Black.copy(alpha = 0.42f),
                        1f to Color.Black.copy(alpha = 0.56f),
                    ),
                )
                drawCapsuleRimHighlight(rimInk, d, spec.isMonochrome)
            }
            WidgetSkinForm.WIDE -> {
                drawPosterCardBackdrop(palette, spec.isMonochrome)
                val gutter = w * 0.50f
                val coverSize = Size((w - gutter).coerceAtLeast(1f), h)
                val mask = Path().apply { addPosterSidewaysMask(size, gutter) }
                val arc = PosterSidewaysArc(coverSize, outward = 0f, verticalInset = 0f)
                drawPosterClippedSideways(mask, arc.path, cover, Rect(0f, 0f, coverSize.width, h), rimInk, d, spec.isRtl)
                drawTopSpecularSheen(d)
            }
            WidgetSkinForm.COMPACT -> {
                drawPosterCardBackdrop(palette, spec.isMonochrome)
                val footer = (spec.bandPx * 0.86f).coerceIn(h * 0.26f, h * 0.58f)
                val coverHeight = (h - footer).coerceAtLeast(1f)
                val mask = Path().apply { addPosterMask(size, footer = footer, fraction = 1f) }
                clipPath(mask) {
                    if (cover != null) {
                        drawCroppedCover(cover, Rect(0f, 0f, w, coverHeight))
                    } else {
                        drawStudioBackdrop(palette, accent, tintAmount = 0.40f, isMonochrome = spec.isMonochrome)
                    }
                    // Subtle lower vignette inside artwork so the curved rim stands out cleanly.
                    drawRect(
                        Brush.verticalGradient(
                            0.62f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.28f),
                            startY = 0f,
                            endY = coverHeight,
                        ),
                        size = Size(w, coverHeight),
                    )
                }
                val arc = PosterArc(Size(w, coverHeight), inward = 0f, horizontalInset = 0f, curveHeight = coverHeight)
                drawPath(arc.path, rimInk.copy(alpha = 0.26f), style = Stroke(4.5f * d, cap = StrokeCap.Round))
                drawPath(arc.path, rimInk.copy(alpha = 0.90f), style = Stroke(1.6f * d, cap = StrokeCap.Round))
                drawBottomLegibilityScrim(spec.bandPx.toFloat(), strength = 0.72f)
                drawTopSpecularSheen(d)
            }
        }
    }

    private fun DrawScope.drawPosterClippedSideways(
        mask: Path,
        arcPath: Path,
        cover: ImageBitmap?,
        coverRect: Rect,
        rimInk: Color,
        density: Float,
        isRtl: Boolean,
    ) {
        val w = size.width
        val h = size.height
        val targetRect = if (isRtl) Rect(w - coverRect.right, 0f, w - coverRect.left, h) else coverRect
        val paintCoverAndRim: DrawScope.() -> Unit = {
            clipPath(mask) {
                if (isRtl) {
                    // Counter-mirror so cover artwork itself is never horizontally reversed in RTL.
                    withTransform({ scale(-1f, 1f, pivot = Offset(w / 2f, h / 2f)) }) {
                        if (cover != null) {
                            drawCroppedCover(cover, targetRect)
                        } else {
                            drawRect(
                                Brush.linearGradient(listOf(Color(0xFF343B52), Color(0xFF191D2B))),
                                topLeft = targetRect.topLeft,
                                size = targetRect.size,
                            )
                        }
                    }
                } else {
                    if (cover != null) {
                        drawCroppedCover(cover, coverRect)
                    } else {
                        drawRect(
                            Brush.linearGradient(listOf(Color(0xFF343B52), Color(0xFF191D2B))),
                            topLeft = coverRect.topLeft,
                            size = coverRect.size,
                        )
                    }
                }
            }
            drawPath(arcPath, rimInk.copy(alpha = 0.28f), style = Stroke(5f * density, cap = StrokeCap.Round))
            drawPath(arcPath, rimInk.copy(alpha = 0.92f), style = Stroke(1.7f * density, cap = StrokeCap.Round))
        }
        if (isRtl) {
            withTransform({ scale(-1f, 1f, pivot = Offset(w / 2f, h / 2f)) }) { paintCoverAndRim() }
        } else {
            paintCoverAndRim()
        }
    }

    private fun DrawScope.drawPosterCardBackdrop(palette: Color, isMonochrome: Boolean) {
        val top = if (isMonochrome) Color(0xFF17181C) else lerp(Color(0xFF12141E), palette, 0.34f)
        val bottom = if (isMonochrome) Color(0xFF0A0B0E) else lerp(Color(0xFF07080D), palette, 0.20f)
        drawRect(Brush.verticalGradient(listOf(top, bottom)))
    }

    // ---- Tape Deck ----

    private fun DrawScope.drawTapeDeckSkin(
        spec: WidgetSkinSpec,
        cover: ImageBitmap?,
        palette: Color,
        accent: Color,
    ) {
        val w = size.width
        val h = size.height
        val d = spec.density.coerceAtLeast(1f)
        val colors = reelColors(spec.tapeDeckAppearance, palette)
        val effects = GraphicsEffects()
        when (spec.form) {
            WidgetSkinForm.PILL_BADGE -> {
                val wound = widgetWoundTape(colors)
                val r = min(w, h) * 0.49f
                val c = Offset(w / 2f, h / 2f)
                val reel = ReelArt(c, r, colors, d, wound, effects)
                drawReelBase(reel, r * 0.78f, angle = 24f, onto = false)
                drawReelFront(reel, angle = 24f, blankHub = false, cover = spec.tapeDeckAppearance.cover)
                drawReelCoverImage(reel, cover, angle = 24f, mode = spec.tapeDeckAppearance.cover)
                drawHubFittings(reel, angle = 24f, cover = spec.tapeDeckAppearance.cover)
            }
            WidgetSkinForm.PILL_BODY -> {
                drawTapeFaceplateBackdrop(palette, spec.isMonochrome)
                // Magnetic tape hairline running along the bottom edge of the capsule.
                val tapeY = h - 4f * d
                drawLine(
                    colors.tapeLight.copy(alpha = 0.55f),
                    start = Offset(w * 0.16f, tapeY),
                    end = Offset(w * 0.88f, tapeY),
                    strokeWidth = 1.5f * d,
                    cap = StrokeCap.Round,
                )
                // Tiny glowing green optical sensor LED on the End edge when playing.
                val ledX = if (spec.isRtl) w * 0.08f else w * 0.92f
                val led = Offset(ledX, h * 0.24f)
                if (spec.isPlaying) {
                    drawCircle(
                        Brush.radialGradient(
                            0f to Color(0xAA59F08A),
                            1f to Color.Transparent,
                            center = led,
                            radius = 7f * d,
                        ),
                        radius = 7f * d,
                        center = led,
                    )
                    drawCircle(Color(0xFF72F79E), 2.2f * d, led)
                } else {
                    drawCircle(Color(0xFF2E333C), 2.2f * d, led)
                }
                drawCapsuleRimHighlight(accent, d, spec.isMonochrome)
            }
            WidgetSkinForm.WIDE,
            WidgetSkinForm.COMPACT,
            -> {
                val wound = widgetWoundTape(colors)
                drawTapeFaceplateBackdrop(palette, spec.isMonochrome)
                val bandShare = if (spec.form == WidgetSkinForm.WIDE) 0.78f else 0.84f
                val deckH = (h - spec.bandPx * bandShare).coerceAtLeast(h * 0.50f)
                val g = ReelsGeometry(
                    size = Size(w, deckH),
                    landscape = true,
                    wholeReels = true,
                    levelReels = true,
                )
                val supplyArt = ReelArt(g.supply, g.radius, colors, d, wound, effects)
                val takeUpArt = ReelArt(g.takeUp, g.radius, colors, d, wound, effects)
                val deck = DeckArt(g, shadows = true)
                val supplyPack = g.radius * 0.80f
                val takeUpPack = g.radius * 0.62f
                val supplyAngle = if (spec.isPlaying) 28f else 12f
                val takeUpAngle = if (spec.isPlaying) 64f else 48f

                drawReelBase(supplyArt, supplyPack, supplyAngle, onto = false)
                drawReelBase(takeUpArt, takeUpPack, takeUpAngle, onto = true)
                drawTape(
                    deck = deck,
                    supplyPack = supplyPack,
                    takeUpPack = takeUpPack,
                    from = 0f,
                    to = 1f,
                    travel = if (spec.isPlaying) 0.4f else 0f,
                    colors = colors,
                )
                drawDeck(deck = deck, travel = 0f, tapeInSensor = spec.isPlaying)

                val coverMode = spec.tapeDeckAppearance.cover
                drawReelFront(supplyArt, supplyAngle, blankHub = false, cover = coverMode)
                drawReelCoverImage(supplyArt, cover, supplyAngle, coverMode)
                drawHubFittings(supplyArt, supplyAngle, coverMode)

                val coverOnBoth = coverMode != ReelCover.CENTER && cover != null
                drawReelFront(takeUpArt, takeUpAngle, blankHub = !coverOnBoth, cover = coverMode)
                if (coverOnBoth) {
                    drawReelCoverImage(takeUpArt, cover, takeUpAngle, coverMode)
                }
                drawHubFittings(takeUpArt, takeUpAngle, if (coverOnBoth) coverMode else ReelCover.CENTER)

                drawBottomLegibilityScrim(spec.bandPx.toFloat(), strength = 0.88f)
                drawTopSpecularSheen(d)
            }
        }
    }

    private fun DrawScope.drawReelCoverImage(
        art: ReelArt,
        cover: ImageBitmap?,
        angle: Float,
        mode: ReelCover,
    ) {
        if (cover == null || art.radius <= 0f) return
        val c = art.c
        when (mode) {
            ReelCover.CENTER -> {
                val hubR = art.radius * REEL_HUB_FRACTION
                val rect = Rect(c, hubR)
                clipPath(Path().apply { addOval(rect) }) {
                    drawCroppedCover(cover, rect)
                }
            }
            ReelCover.WHOLE_REEL -> {
                val rect = Rect(c, art.radius)
                rotate(angle, c) {
                    clipPath(art.flange) {
                        rotate(-angle, c) { drawCroppedCover(cover, rect) }
                    }
                }
            }
            ReelCover.FULL -> {
                val rect = Rect(c, art.radius)
                clipPath(Path().apply { addOval(rect) }) {
                    drawCroppedCover(cover, rect)
                }
            }
        }
    }

    private fun DrawScope.drawTapeFaceplateBackdrop(palette: Color, isMonochrome: Boolean) {
        val top = if (isMonochrome) Color(0xFF1A1B1F) else lerp(Color(0xFF171920), palette, 0.14f)
        val bottom = Color(0xFF0A0B0F)
        drawRect(Brush.verticalGradient(listOf(top, bottom)))
        // Brushed aluminum horizontal studio sheen across the deck faceplate.
        drawRect(
            Brush.horizontalGradient(
                0f to Color.Transparent,
                0.32f to Color.White.copy(alpha = 0.05f),
                0.68f to Color.Transparent,
                1f to Color.White.copy(alpha = 0.03f),
            ),
        )
    }

    // ---- Speaker ----

    private fun DrawScope.drawSpeakerSkin(
        spec: WidgetSkinSpec,
        cover: ImageBitmap?,
        palette: Color,
        accent: Color,
    ) {
        val w = size.width
        val h = size.height
        val d = spec.density.coerceAtLeast(1f)
        val colors = speakerColors(spec.speakerAppearance, palette)
        val grain = SpeakerGrain.brush()
        val push = if (spec.isPlaying) 0.16f else 0f
        val lit = if (spec.isPlaying) 0.90f else 0.35f
        when (spec.form) {
            WidgetSkinForm.PILL_BADGE -> {
                val side = min(w, h)
                drawSpeakerDriverAt(
                    cx = w / 2f,
                    cy = h / 2f,
                    stageSide = side * 1.06f,
                    spec = spec,
                    cover = cover,
                    colors = colors,
                    accent = accent,
                    grain = null,
                    push = push,
                    lit = lit,
                    detailed = false,
                )
            }
            WidgetSkinForm.PILL_BODY -> {
                drawStudioBackdrop(palette, accent, tintAmount = 0.18f, isMonochrome = spec.isMonochrome)
                val glowX = if (spec.isRtl) w * 0.86f else w * 0.14f
                drawCircle(
                    Brush.radialGradient(
                        0f to accent.copy(alpha = if (spec.isPlaying) 0.24f else 0.12f),
                        1f to Color.Transparent,
                        center = Offset(glowX, h / 2f),
                        radius = h * 1.25f,
                    ),
                    radius = h * 1.25f,
                    center = Offset(glowX, h / 2f),
                )
                drawCapsuleRimHighlight(accent, d, spec.isMonochrome)
            }
            WidgetSkinForm.WIDE -> {
                drawStudioBackdrop(palette, accent, tintAmount = 0.16f, isMonochrome = spec.isMonochrome)
                val stageSide = min(h * 0.96f, w * 0.44f).coerceAtLeast(24f)
                val cx = if (spec.isRtl) w * 0.765f else w * 0.235f
                val cy = h * 0.50f
                drawSpeakerDriverAt(
                    cx = cx,
                    cy = cy,
                    stageSide = stageSide,
                    spec = spec,
                    cover = cover,
                    colors = colors,
                    accent = accent,
                    grain = grain,
                    push = push,
                    lit = lit,
                    detailed = true,
                )
                drawTopSpecularSheen(d)
            }
            WidgetSkinForm.COMPACT -> {
                drawStudioBackdrop(palette, accent, tintAmount = 0.16f, isMonochrome = spec.isMonochrome)
                val stageH = (h - spec.bandPx * 0.84f).coerceAtLeast(h * 0.48f)
                val stageSide = min(w * 0.86f, stageH * 0.96f).coerceAtLeast(24f)
                drawSpeakerDriverAt(
                    cx = w * 0.50f,
                    cy = stageH * 0.52f,
                    stageSide = stageSide,
                    spec = spec,
                    cover = cover,
                    colors = colors,
                    accent = accent,
                    grain = grain,
                    push = push,
                    lit = lit,
                    detailed = true,
                )
                drawBottomLegibilityScrim(spec.bandPx.toFloat(), strength = 0.84f)
                drawTopSpecularSheen(d)
            }
        }
    }

    private fun DrawScope.drawSpeakerDriverAt(
        cx: Float,
        cy: Float,
        stageSide: Float,
        spec: WidgetSkinSpec,
        cover: ImageBitmap?,
        colors: com.music.bitchord.ui.player.layouts.speaker.SpeakerColors,
        accent: Color,
        grain: Brush?,
        push: Float,
        lit: Float,
        detailed: Boolean,
    ) {
        val d = spec.density.coerceAtLeast(1f)
        val stageSize = Size(stageSide, stageSide)
        val g = SpeakerGeometry(stageSize, centered = true)
        val left = cx - stageSide / 2f
        val top = cy - stageSide / 2f
        translate(left, top) {
            drawSpeakerFrame(g, g.center, colors, grain)
            drawSpeakerSurround(g, colors, SurroundLight(g.center), grain, push = push, glow = lit)
            val coneDiam = g.coneRadius * 2f
            val coneTex = ConeTexture(Size(coneDiam, coneDiam), spec.speakerAppearance.finish, d, detailed)
            translate(g.center.x - g.coneRadius, g.center.y - g.coneRadius) {
                drawSpeakerCone(coneTex, colors, spec.speakerAppearance.finish, grain, d)
            }
            val bezel = BezelLight(g.center, g.capRadius)
            drawScreenBezel(bezel, push = push, lit = lit, glowColor = accent)
            val capRect = Rect(g.center, g.capRadius)
            clipPath(Path().apply { addOval(capRect) }) {
                if (cover != null) {
                    drawCroppedCover(cover, capRect)
                } else {
                    drawCircle(
                        Brush.radialGradient(
                            0f to lerp(accent, Color.White, 0.14f),
                            1f to Color(0xFF101218),
                            center = g.center,
                            radius = g.capRadius,
                        ),
                        radius = g.capRadius,
                        center = g.center,
                    )
                }
                // Subtle diagonal glass screen reflection matching the Now Playing speaker display.
                drawCircle(
                    Brush.linearGradient(
                        0f to Color.White.copy(alpha = 0.22f),
                        0.42f to Color.Transparent,
                        1f to Color.Transparent,
                        start = capRect.topLeft,
                        end = capRect.bottomRight,
                    ),
                    radius = g.capRadius,
                    center = g.center,
                )
            }
        }
    }

    // ---- Standard fallback & shared chrome helpers ----

    private fun DrawScope.drawStandardFallback(
        spec: WidgetSkinSpec,
        cover: ImageBitmap?,
        palette: Color,
        accent: Color,
    ) {
        if (cover != null) {
            drawCroppedCover(cover, Rect(Offset.Zero, size))
        } else {
            drawStudioBackdrop(palette, accent, tintAmount = 0.22f, isMonochrome = spec.isMonochrome)
        }
        drawBottomLegibilityScrim(spec.bandPx.toFloat(), strength = 0.78f)
    }

    private fun DrawScope.drawStudioBackdrop(
        palette: Color,
        accent: Color,
        tintAmount: Float,
        isMonochrome: Boolean,
    ) {
        val topLeft = if (isMonochrome) Color(0xFF1B1C20) else lerp(Color(0xFF12141B), palette, tintAmount)
        val bottomRight = if (isMonochrome) Color(0xFF0A0B0D) else lerp(Color(0xFF07080C), palette, tintAmount * 0.45f)
        drawRect(
            Brush.linearGradient(
                listOf(topLeft, bottomRight),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
        )
        if (!isMonochrome) {
            drawCircle(
                Brush.radialGradient(
                    0f to accent.copy(alpha = 0.14f),
                    1f to Color.Transparent,
                    center = Offset(size.width * 0.25f, size.height * 0.20f),
                    radius = size.maxDimension * 0.85f,
                ),
                radius = size.maxDimension * 0.85f,
                center = Offset(size.width * 0.25f, size.height * 0.20f),
            )
        }
    }

    private fun DrawScope.drawBottomLegibilityScrim(bandPx: Float, strength: Float) {
        if (bandPx <= 0f) return
        val top = (size.height - bandPx * 1.45f).coerceAtLeast(0f)
        drawRect(
            Brush.verticalGradient(
                0f to Color.Transparent,
                0.42f to Color.Black.copy(alpha = strength * 0.48f),
                1f to Color.Black.copy(alpha = strength),
                startY = top,
                endY = size.height,
            ),
            topLeft = Offset(0f, top),
            size = Size(size.width, size.height - top),
        )
    }

    private fun DrawScope.drawTopSpecularSheen(density: Float) {
        val sheenH = (26f * density).coerceAtMost(size.height * 0.30f)
        drawRect(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.10f),
                1f to Color.Transparent,
                startY = 0f,
                endY = sheenH,
            ),
            size = Size(size.width, sheenH),
        )
    }

    private fun DrawScope.drawCapsuleRimHighlight(accent: Color, density: Float, isMonochrome: Boolean) {
        val rimColor = if (isMonochrome) Color.White.copy(alpha = 0.16f) else lerp(accent, Color.White, 0.42f).copy(alpha = 0.34f)
        val stroke = (1.1f * density).coerceAtLeast(1f)
        val inset = stroke / 2f
        val r = (size.height / 2f - inset).coerceAtLeast(1f)
        drawRoundRect(
            color = rimColor,
            topLeft = Offset(inset, inset),
            size = Size((size.width - stroke).coerceAtLeast(1f), (size.height - stroke).coerceAtLeast(1f)),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
            style = Stroke(stroke),
        )
    }

    private fun DrawScope.drawCroppedCover(cover: ImageBitmap, dst: Rect) {
        val dstW = dst.width.roundToInt().coerceAtLeast(1)
        val dstH = dst.height.roundToInt().coerceAtLeast(1)
        val srcW = cover.width.coerceAtLeast(1)
        val srcH = cover.height.coerceAtLeast(1)
        val scale = maxOf(dstW.toFloat() / srcW, dstH.toFloat() / srcH)
        val sampleW = (dstW / scale).roundToInt().coerceIn(1, srcW)
        val sampleH = (dstH / scale).roundToInt().coerceIn(1, srcH)
        val srcLeft = ((srcW - sampleW) / 2).coerceIn(0, srcW - sampleW)
        val srcTop = ((srcH - sampleH) / 2).coerceIn(0, srcH - sampleH)
        drawImage(
            image = cover,
            srcOffset = IntOffset(srcLeft, srcTop),
            srcSize = IntSize(sampleW, sampleH),
            dstOffset = IntOffset(dst.left.roundToInt(), dst.top.roundToInt()),
            dstSize = IntSize(dstW, dstH),
            filterQuality = FilterQuality.High,
        )
    }

    private const val WOUND_CACHE_PX = 160

    /** Dedicated widget-only wound-tape cache so 160px widget draws never evict Now Playing's full-res cache. */
    private var cachedWoundColor: Color? = null
    private var cachedWoundImage: java.lang.ref.WeakReference<ImageBitmap> = java.lang.ref.WeakReference(null)

    @Synchronized
    private fun widgetWoundTape(colors: com.music.bitchord.ui.player.layouts.tapedeck.ReelColors): ImageBitmap {
        val existing = cachedWoundImage.get()
        if (existing != null && cachedWoundColor == colors.tapeMid) return existing
        val created = woundTape(colors, WOUND_CACHE_PX)
        cachedWoundColor = colors.tapeMid
        cachedWoundImage = java.lang.ref.WeakReference(created)
        return created
    }
}
