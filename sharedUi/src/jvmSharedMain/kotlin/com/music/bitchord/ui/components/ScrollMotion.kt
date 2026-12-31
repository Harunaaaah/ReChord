package com.music.bitchord.ui.components

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Leading scroll-fade width for horizontal carousels. Kept strictly narrower than [PAGE_GUTTER]
 * (16.dp) so a card snapped flush to the start margin stays 100% opaque while cards scrolling
 * past the viewport edge dissolve smoothly instead of hard-clipping.
 */
val HORIZONTAL_EDGE_FADE_WIDTH: Dp = 14.dp

internal const val ARTIST_HERO_PARALLAX_FACTOR: Float = 0.45f
internal const val CAROUSEL_OFF_LEAD_SCALE: Float = 0.96f

/** Pure ratio of the leading edge fade relative to viewport width, clamped to [0f, 0.25f]. */
fun resolveHorizontalEdgeFadeFraction(edgeWidthPx: Float, widthPx: Float): Float {
    if (edgeWidthPx <= 0f || widthPx <= 0f) return 0f
    return (edgeWidthPx / widthPx).coerceIn(0f, 0.25f)
}

/**
 * Pure counter-shift (in px) applied inside the clipped artist hero container so the artwork
 * drifts at `(1 - ARTIST_HERO_PARALLAX_FACTOR)` speed while the container bottom wash stays
 * locked 1:1 to the track list. Always `0f` when [reduceAnimation] is enabled.
 */
fun resolveArtistHeroParallaxPx(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    artHeightPx: Float,
    reduceAnimation: Boolean,
): Float {
    if (reduceAnimation || artHeightPx <= 0f) return 0f
    if (firstVisibleItemIndex != 0 || firstVisibleItemScrollOffset <= 0) return 0f
    return (firstVisibleItemScrollOffset.toFloat() * ARTIST_HERO_PARALLAX_FACTOR)
        .coerceIn(0f, artHeightPx * ARTIST_HERO_PARALLAX_FACTOR)
}

/**
 * Pure lead-card focus scale for large horizontal carousels: `1f` when snapped flush at the
 * leading edge (`itemOffsetPx == 0`), easing linearly down to [CAROUSEL_OFF_LEAD_SCALE] one full
 * card away. Always `1f` when [reduceAnimation] is enabled.
 */
fun resolveCarouselLeadScale(
    itemOffsetPx: Int,
    itemSizePx: Int,
    reduceAnimation: Boolean,
): Float {
    if (reduceAnimation || itemSizePx <= 0) return 1f
    val distance = (abs(itemOffsetPx).toFloat() / itemSizePx.toFloat()).coerceIn(0f, 1f)
    return 1f - (1f - CAROUSEL_OFF_LEAD_SCALE) * distance
}

/**
 * Applies a subtle leading-edge alpha fade once [state] has scrolled past item 0.
 *
 * Resting rows (`!canScrollBackward`) bypass offscreen compositing completely so idle shelves
 * incur zero GPU layer overhead. Automatically flips start/end in RTL layouts.
 */
@Composable
fun Modifier.horizontalScrollEdgeFade(
    state: LazyListState,
    edgeWidth: Dp = HORIZONTAL_EDGE_FADE_WIDTH,
): Modifier {
    if (edgeWidth <= 0.dp) return this
    val showLeadingFade by remember(state) { derivedStateOf { state.canScrollBackward } }
    if (!showLeadingFade) return this
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val stop = resolveHorizontalEdgeFadeFraction(edgeWidth.toPx(), size.width)
            if (stop > 0f) {
                val mask = if (layoutDirection == LayoutDirection.Rtl) {
                    Brush.horizontalGradient(
                        0f to Color.Black,
                        (1f - stop) to Color.Black,
                        1f to Color.Transparent,
                    )
                } else {
                    Brush.horizontalGradient(
                        0f to Color.Transparent,
                        stop to Color.Black,
                        1f to Color.Black,
                    )
                }
                drawRect(brush = mask, blendMode = BlendMode.DstIn)
            }
        }
}

/**
 * Draw-phase focus scale (`0.96f -> 1f`) for large horizontal carousel cards as they settle into
 * the leading slot. Reads [rowState] strictly in the draw phase (zero recompositions) and is a
 * no-op when [reduceAnimation] is enabled.
 */
fun Modifier.carouselLeadLift(
    rowState: LazyListState,
    index: Int,
    reduceAnimation: Boolean,
): Modifier {
    if (reduceAnimation) return this
    return graphicsLayer {
        val info = rowState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        val scale = if (info != null) {
            resolveCarouselLeadScale(info.offset, info.size, reduceAnimation = false)
        } else {
            1f
        }
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Unified row placement/insert/remove gliding for sortable & filterable `LazyColumn`/`LazyRow`
 * items. No-op when [reduceAnimation] is enabled.
 */
fun LazyItemScope.rechordAnimateItem(reduceAnimation: Boolean): Modifier =
    if (reduceAnimation) {
        Modifier
    } else {
        Modifier.animateItem(
            fadeInSpec = tween(durationMillis = 180),
            placementSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
            fadeOutSpec = tween(durationMillis = 150),
        )
    }

/**
 * Unified grid item placement/insert/remove gliding for sortable & filterable `LazyVerticalGrid`
 * items. No-op when [reduceAnimation] is enabled.
 */
fun LazyGridItemScope.rechordAnimateItem(reduceAnimation: Boolean): Modifier =
    if (reduceAnimation) {
        Modifier
    } else {
        Modifier.animateItem(
            fadeInSpec = tween(durationMillis = 180),
            placementSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
            fadeOutSpec = tween(durationMillis = 150),
        )
    }
