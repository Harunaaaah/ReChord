package com.music.bitchord.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.ui.effects.LocalGraphicsEffects
import com.music.bitchord.ui.graphics.ColorUtils
import com.music.bitchord.ui.graphics.smootherStep
import com.music.bitchord.ui.player.PlayerSettings
import com.music.bitchord.ui.player.automix.rememberArtworkSeedArgb
import com.music.bitchord.ui.theme.LocalAccentStyle
import com.music.bitchord.ui.theme.LocalReChordAccent
import com.music.bitchord.ui.theme.LocalReChordGradient
import com.music.bitchord.ui.theme.isAmoledScheme

private val AURA_HEIGHT = 320.dp
private val AURA_FADE_DISTANCE = 260.dp
private const val NEUTRAL_CHROMA_THRESHOLD = 0.12f
private const val TRACKED_PREFIX_ITEMS = 6

/**
 * Pure scroll-fade curve for [AmbientScreenAura].
 *
 * Uses [prefixItemHeightsPx] (measured heights of the leading list items) so
 * scrolling past a short header item (e.g. a 72 dp top spacer or title) fades
 * continuously into the next item without popping abruptly to 0.
 */
internal fun ambientAuraScrollAlpha(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    fadeDistancePx: Float,
    prefixItemHeightsPx: IntArray = IntArray(0),
): Float {
    if (fadeDistancePx <= 0f) {
        return if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset <= 0) 1f else 0f
    }
    val scrolledPx: Float = when {
        firstVisibleItemIndex == 0 -> firstVisibleItemScrollOffset.coerceAtLeast(0).toFloat()
        firstVisibleItemIndex in 1..prefixItemHeightsPx.size -> {
            var sum = 0f
            for (i in 0 until firstVisibleItemIndex) {
                val h = prefixItemHeightsPx[i]
                if (h <= 0) return 0f
                sum += h
            }
            sum + firstVisibleItemScrollOffset.coerceAtLeast(0)
        }
        else -> return 0f
    }
    val progress = (scrolledPx / fadeDistancePx).coerceIn(0f, 1f)
    return 1f - smootherStep(progress)
}

/**
 * Resolves the ambient wash primary color from the playing artwork [seedArgb],
 * falling back to [accentColor] when idle or when the cover is near-monochrome
 * (RGB chroma below [NEUTRAL_CHROMA_THRESHOLD]) so grayscale sleeves never tint
 * reddish/washed-out. Returns [Color.Transparent] in pure Monochrome when idle.
 */
internal fun resolveAmbientAuraPrimary(
    seedArgb: Int?,
    accentColor: Color,
    isMonochrome: Boolean,
    isDark: Boolean,
): Color {
    val tunedSeed = seedArgb?.let { argb ->
        val raw = Color(argb)
        val chroma = maxOf(raw.red, raw.green, raw.blue) - minOf(raw.red, raw.green, raw.blue)
        if (chroma < NEUTRAL_CHROMA_THRESHOLD) {
            null
        } else {
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(argb, hsl)
            hsl[1] = hsl[1].coerceIn(0.45f, 0.85f)
            hsl[2] = if (isDark) hsl[2].coerceIn(0.42f, 0.62f) else hsl[2].coerceIn(0.48f, 0.68f)
            Color(ColorUtils.HSLToColor(hsl))
        }
    }
    if (tunedSeed != null) return tunedSeed
    if (isMonochrome || accentColor == Color.Unspecified) return Color.Transparent
    return accentColor
}

/**
 * Scroll-fading top cover-art ambient wash for Home and Library screens.
 *
 * - Suppressed completely in AMOLED (`background == Color.Black`) and when
 *   [GraphicsEffects.ambientChrome][com.music.bitchord.data.settings.GraphicsEffects.ambientChrome]
 *   is off (`LOW` preset or manual toggle).
 * - Zero blur pass: uses height-bounded `smootherStep` radial gradients drawn
 *   in `drawBehind` so every blob reaches `0f` alpha strictly before the box's
 *   bottom edge at any viewport width (phone, landscape, or tablet), with zero
 *   recomposition during scroll.
 */
@Composable
fun AmbientScreenAura(
    artworkUrl: String?,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val effects = LocalGraphicsEffects.current
    val colorScheme = MaterialTheme.colorScheme
    val background = colorScheme.background
    val isAmoled = colorScheme.isAmoledScheme()
    if (!effects.ambientChrome || isAmoled) return

    val isDark = background.luminance() < 0.5f
    val accentStyle = LocalAccentStyle.current
    val isMonochrome = accentStyle == AccentStyle.MONOCHROME
    val accent = LocalReChordAccent.current
    val gradient = LocalReChordGradient.current
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()

    val seedArgb = rememberArtworkSeedArgb(artworkUrl)
    val targetPrimary = resolveAmbientAuraPrimary(
        seedArgb = seedArgb,
        accentColor = accent,
        isMonochrome = isMonochrome,
        isDark = isDark,
    )
    val targetSecondary = when {
        targetPrimary == Color.Transparent -> Color.Transparent
        seedArgb == null && gradient.size >= 2 -> gradient[1]
        gradient.size >= 3 -> gradient[2]
        else -> targetPrimary
    }

    val spec = if (reduceAnimation) snap<Color>() else tween<Color>(durationMillis = 700)
    val primaryColor by animateColorAsState(targetValue = targetPrimary, animationSpec = spec, label = "auraPrimary")
    val secondaryColor by animateColorAsState(targetValue = targetSecondary, animationSpec = spec, label = "auraSecondary")

    if (primaryColor == Color.Transparent && secondaryColor == Color.Transparent) return

    // Soft enough that headings and cards stay high-contrast while giving Home/Library unmistakable depth.
    val basePrimaryAlpha = if (isDark) 0.28f else 0.15f
    val baseSecondaryAlpha = if (isDark) 0.18f else 0.10f
    // Cached heights of the first few list items survive tab switches so restored scroll positions fade smoothly.
    val prefixHeights = rememberSaveable(listState) { IntArray(TRACKED_PREFIX_ITEMS) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(AURA_HEIGHT)
            .drawBehind {
                for (item in listState.layoutInfo.visibleItemsInfo) {
                    if (item.index in 0 until TRACKED_PREFIX_ITEMS && item.size > 0) {
                        prefixHeights[item.index] = item.size
                    }
                }
                val fadeAlpha = ambientAuraScrollAlpha(
                    firstVisibleItemIndex = listState.firstVisibleItemIndex,
                    firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                    fadeDistancePx = AURA_FADE_DISTANCE.toPx(),
                    prefixItemHeightsPx = prefixHeights,
                )
                if (fadeAlpha <= 0.004f) return@drawBehind

                val width = size.width
                val height = size.height
                if (width <= 0f || height <= 0f) return@drawBehind

                // Keep center.y + radius <= height so alpha is strictly 0 at the bottom edge
                // across both phones and wide tablet screens (zero horizontal seam).
                val pAlpha = basePrimaryAlpha * fadeAlpha
                if (primaryColor != Color.Transparent && pAlpha > 0.003f) {
                    val primaryRadius = height * 0.96f
                    drawRect(
                        brush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0.00f to primaryColor.copy(alpha = pAlpha),
                                0.35f to primaryColor.copy(alpha = pAlpha * 0.62f),
                                0.68f to primaryColor.copy(alpha = pAlpha * 0.20f),
                                1.00f to Color.Transparent,
                            ),
                            center = Offset(width * 0.24f, 0f),
                            radius = primaryRadius,
                        ),
                    )
                    if (width > height * 1.4f) {
                        // Wide screens get a center bridge blob so the wash spans cleanly without growing radius > height.
                        drawRect(
                            brush = Brush.radialGradient(
                                colorStops = arrayOf(
                                    0.00f to primaryColor.copy(alpha = pAlpha * 0.65f),
                                    0.45f to primaryColor.copy(alpha = pAlpha * 0.30f),
                                    1.00f to Color.Transparent,
                                ),
                                center = Offset(width * 0.52f, 0f),
                                radius = height * 0.90f,
                            ),
                        )
                    }
                }

                val sAlpha = baseSecondaryAlpha * fadeAlpha
                if (secondaryColor != Color.Transparent && sAlpha > 0.003f) {
                    val secondaryRadius = height * 0.92f
                    drawRect(
                        brush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0.00f to secondaryColor.copy(alpha = sAlpha),
                                0.40f to secondaryColor.copy(alpha = sAlpha * 0.55f),
                                0.75f to secondaryColor.copy(alpha = sAlpha * 0.14f),
                                1.00f to Color.Transparent,
                            ),
                            center = Offset(width * 0.80f, height * 0.04f),
                            radius = secondaryRadius,
                        ),
                    )
                }
            },
    )
}
