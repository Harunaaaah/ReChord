package com.music.bitchord.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.AppBackdropStyle
import com.music.bitchord.ui.effects.LocalGraphicsEffects
import com.music.bitchord.ui.graphics.ColorUtils
import com.music.bitchord.ui.graphics.smootherStep
import com.music.bitchord.ui.player.PlayerSettings
import com.music.bitchord.ui.player.automix.rememberArtworkSeedArgb
import com.music.bitchord.ui.theme.LocalAccentStyle
import com.music.bitchord.ui.theme.LocalAppBackdropStyle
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

/** Resolved 3-blob ambient palette for the full-screen [AppAmbientBackdrop]. */
internal data class AppBackdropPalette(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
)

/**
 * Resolves the 3 ambient mesh colors for [AppAmbientBackdrop].
 *
 * - [AccentStyle.MONOCHROME]: returns all [Color.Transparent] so pure monochrome stays neutral.
 * - [AccentStyle.DYNAMIC]: driven by the playing track's artwork colors (with neutral/idle
 *   fallback to [accentColor] / [gradient]).
 * - Named accents ([AccentStyle.RECHORD], [AccentStyle.WARM_AMBER], [AccentStyle.STUDIO_COBALT],
 *   [AccentStyle.CRIMSON], [AccentStyle.EMERALD]): anchored to the chosen accent's own gradient
 *   so switching accent colors transforms the entire app backdrop immediately, blending gently
 *   with chromatic playing artwork on the primary blob.
 */
internal fun resolveAppBackdropPalette(
    accentStyle: AccentStyle,
    accentColor: Color,
    gradient: List<Color>,
    seedArgb: Int?,
    isDark: Boolean,
): AppBackdropPalette {
    if (accentStyle == AccentStyle.MONOCHROME) {
        return AppBackdropPalette(Color.Transparent, Color.Transparent, Color.Transparent)
    }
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
    val safeAccent = accentColor.takeUnless { it == Color.Unspecified } ?: Color.Transparent
    val g0 = gradient.getOrNull(0)?.takeUnless { it == Color.Unspecified } ?: safeAccent
    val g1 = gradient.getOrNull(1)?.takeUnless { it == Color.Unspecified } ?: g0
    val g2 = gradient.getOrNull(2)?.takeUnless { it == Color.Unspecified } ?: g1

    return if (accentStyle == AccentStyle.DYNAMIC) {
        val primary = tunedSeed ?: g0
        AppBackdropPalette(primary = primary, secondary = g1, tertiary = g2)
    } else {
        val primary = if (tunedSeed != null && g0 != Color.Transparent) {
            lerp(g0, tunedSeed, 0.25f)
        } else {
            g0
        }
        AppBackdropPalette(primary = primary, secondary = g1, tertiary = g2)
    }
}

/**
 * Computes the 4 vertical color stops for [AppBackdropStyle.GRADIENT] from the resolved
 * [palette] so top headers glow richly in the active Dynamic or Color theme tone and
 * melt seamlessly into the page surface without hurting list contrast.
 */
internal fun resolveBackdropGradientStops(
    palette: AppBackdropPalette,
    isDark: Boolean,
): Array<Pair<Float, Color>> {
    val topAlpha = (if (isDark) 0.42f else 0.24f) * palette.primary.alpha
    val midAlpha = (if (isDark) 0.26f else 0.14f) * palette.secondary.alpha
    val lowAlpha = (if (isDark) 0.10f else 0.05f) * palette.tertiary.alpha
    return arrayOf(
        0.00f to palette.primary.copy(alpha = topAlpha),
        0.36f to palette.secondary.copy(alpha = midAlpha),
        0.72f to palette.tertiary.copy(alpha = lowAlpha),
        1.00f to Color.Transparent,
    )
}

/**
 * Stable draw-phase state holder for [AppAmbientBackdrop].
 *
 * Exposes animated [State] handles instead of raw [Color] values so [AppPageHost] and
 * [PageDestinationSlot] never recompose during 650ms track/accent fades — only `drawBehind`
 * invalidates.
 */
@Stable
class AppAmbientBackdropState internal constructor(
    val active: Boolean,
    internal val style: AppBackdropStyle,
    internal val primary: State<Color>,
    internal val secondary: State<Color>,
    internal val tertiary: State<Color>,
)

/**
 * Provides the hoisted [AppAmbientBackdropState] specifically to `Release` / detail destinations
 * (such as Local Music category subpages, Downloads, SMB/WebDAV, and coverless playlists) whose
 * host slot skipped drawing [AppAmbientBackdrop] so album/artist pages with `DetailMeshBackdrop`
 * avoid double-drawing. Null on Tab/Route destinations that already draw [AppAmbientBackdrop]
 * at the host level, and on `:tv` / `:wearos`.
 */
val LocalReleaseAmbientBackdrop = compositionLocalOf<AppAmbientBackdropState?> { null }

/**
 * Animates and holds the resolved 3-blob [AppBackdropPalette] once at the navigation host
 * level so route transitions never reset artwork color extraction or re-trigger a 650ms fade,
 * and color transitions invalidate only `drawBehind` (zero page-host recomposition).
 */
@Composable
fun rememberAppAmbientBackdropState(artworkUrl: String?): AppAmbientBackdropState {
    val effects = LocalGraphicsEffects.current
    val colorScheme = MaterialTheme.colorScheme
    val background = colorScheme.background
    val isAmoled = colorScheme.isAmoledScheme()
    val isDark = background.luminance() < 0.5f
    val accentStyle = LocalAccentStyle.current
    val backdropStyle = LocalAppBackdropStyle.current
    val active = effects.ambientChrome &&
        !isAmoled &&
        accentStyle != AccentStyle.MONOCHROME &&
        backdropStyle != AppBackdropStyle.NONE

    // Use MaterialTheme's discrete (non-animated) primary target color rather than the per-frame
    // animated LocalReChordAccent so AppPageHost never recomposes during 360ms accent fades and
    // the 650ms backdrop tween below never restarts mid-transition.
    val discreteAccent = colorScheme.primary
    val gradient = LocalReChordGradient.current
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()

    val seedArgb = if (active) rememberArtworkSeedArgb(artworkUrl) else null
    val palette = if (active) {
        resolveAppBackdropPalette(
            accentStyle = accentStyle,
            accentColor = discreteAccent,
            gradient = gradient,
            seedArgb = seedArgb,
            isDark = isDark,
        )
    } else {
        AppBackdropPalette(Color.Transparent, Color.Transparent, Color.Transparent)
    }

    val spec = if (reduceAnimation) snap<Color>() else tween<Color>(durationMillis = 650)
    val primaryState = animateColorAsState(palette.primary, spec, label = "appBackdropPrimary")
    val secondaryState = animateColorAsState(palette.secondary, spec, label = "appBackdropSecondary")
    val tertiaryState = animateColorAsState(palette.tertiary, spec, label = "appBackdropTertiary")

    return remember(active, backdropStyle, primaryState, secondaryState, tertiaryState) {
        AppAmbientBackdropState(
            active = active,
            style = backdropStyle,
            primary = primaryState,
            secondary = secondaryState,
            tertiary = tertiaryState,
        )
    }
}

/**
 * Full-screen persistent ambient mesh backdrop shared across Home, Library, Local Music,
 * Search, Settings, and subpages.
 *
 * - Stays across the whole viewport while scrolling (never fades into flat dark).
 * - Strictly suppressed in true AMOLED ([isAmoledScheme]) and when
 *   [GraphicsEffects.ambientChrome][com.music.bitchord.data.settings.GraphicsEffects.ambientChrome]
 *   is off (`LOW` preset or manual toggle).
 * - Zero blur pass: 3 soft radial gradients drawn in `drawBehind` reading animated [State]
 *   handles only during draw (zero recomposition on scroll or track/accent crossfades).
 */
@Composable
fun AppAmbientBackdrop(
    state: AppAmbientBackdropState,
    modifier: Modifier = Modifier,
) {
    if (!state.active) return
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    val primaryAlpha = if (isDark) 0.25f else 0.14f
    val secondaryAlpha = if (isDark) 0.18f else 0.10f
    val tertiaryAlpha = if (isDark) 0.15f else 0.08f
    val gradientBloomAlpha = if (isDark) 0.18f else 0.10f

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val width = size.width
                val height = size.height
                if (width <= 0f || height <= 0f) return@drawBehind
                val maxDim = maxOf(width, height)
                val primaryColor = state.primary.value
                val secondaryColor = state.secondary.value
                val tertiaryColor = state.tertiary.value

                when (state.style) {
                    AppBackdropStyle.NONE -> return@drawBehind
                    AppBackdropStyle.GRADIENT -> {
                        val stops = resolveBackdropGradientStops(
                            palette = AppBackdropPalette(primaryColor, secondaryColor, tertiaryColor),
                            isDark = isDark,
                        )
                        if (stops[0].second.alpha > 0.002f || stops[1].second.alpha > 0.002f) {
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colorStops = stops,
                                    startY = 0f,
                                    endY = height,
                                ),
                            )
                        }
                        val bloomAlpha = gradientBloomAlpha * primaryColor.alpha
                        if (bloomAlpha > 0.002f) {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0.00f to primaryColor.copy(alpha = bloomAlpha),
                                        0.45f to primaryColor.copy(alpha = bloomAlpha * 0.42f),
                                        1.00f to Color.Transparent,
                                    ),
                                    center = Offset(width * 0.50f, height * 0.02f),
                                    radius = maxDim * 0.72f,
                                ),
                            )
                        }
                    }
                    AppBackdropStyle.AMBIENT_MESH -> {
                        val pAlpha = primaryAlpha * primaryColor.alpha
                        if (pAlpha > 0.002f) {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0.00f to primaryColor.copy(alpha = pAlpha),
                                        0.38f to primaryColor.copy(alpha = pAlpha * 0.55f),
                                        0.72f to primaryColor.copy(alpha = pAlpha * 0.16f),
                                        1.00f to Color.Transparent,
                                    ),
                                    center = Offset(width * 0.18f, height * 0.08f),
                                    radius = maxDim * 0.68f,
                                ),
                            )
                        }
                        val sAlpha = secondaryAlpha * secondaryColor.alpha
                        if (sAlpha > 0.002f) {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0.00f to secondaryColor.copy(alpha = sAlpha),
                                        0.40f to secondaryColor.copy(alpha = sAlpha * 0.52f),
                                        0.76f to secondaryColor.copy(alpha = sAlpha * 0.14f),
                                        1.00f to Color.Transparent,
                                    ),
                                    center = Offset(width * 0.88f, height * 0.48f),
                                    radius = maxDim * 0.64f,
                                ),
                            )
                        }
                        val tAlpha = tertiaryAlpha * tertiaryColor.alpha
                        if (tAlpha > 0.002f) {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0.00f to tertiaryColor.copy(alpha = tAlpha),
                                        0.42f to tertiaryColor.copy(alpha = tAlpha * 0.48f),
                                        0.78f to tertiaryColor.copy(alpha = tAlpha * 0.12f),
                                        1.00f to Color.Transparent,
                                    ),
                                    center = Offset(width * 0.22f, height * 0.90f),
                                    radius = maxDim * 0.62f,
                                ),
                            )
                        }
                    }
                }
            },
    )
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
