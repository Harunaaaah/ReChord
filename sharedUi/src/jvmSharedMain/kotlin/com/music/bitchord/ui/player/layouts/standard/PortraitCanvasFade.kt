package com.music.bitchord.ui.player.layouts.standard

/**
 * The widest portrait clip that keeps running full-height behind the controls
 * under [PortraitClipScrim]. Wider portrait clips (such as Apple Music 3:4
 * motion covers at ~0.75) dissolve cleanly above the title, artist, and action
 * buttons instead of bleeding behind them.
 */
internal const val PORTRAIT_SCRIM_MAX_ASPECT = 0.7f

internal data class PortraitCanvasFade(
    val fadeEndPx: Float,
    val fadeFraction: Float,
    val trimmed: Boolean,
)

/**
 * Computes where a top-aligned, width-contained portrait clip dissolves into
 * the backdrop and how tall its smootherstep feather is.
 *
 * - For 3:4-class portrait clips (`aspect >= PORTRAIT_SCRIM_MAX_ASPECT`), locks
 *   the fade start Y coordinate to the exact same `heroHeightPx * (1 - heroFadeFraction)`
 *   as static full-bleed album art so there is zero UI drift when a canvas loads or
 *   swaps. Trims [PortraitCanvasFade.fadeEndPx] to `minOf(rawBottomPx, heroHeightPx)`
 *   so the clip dissolves to 0% opacity right before the lyrics line (or at the
 *   video's own bottom on tall screens) and never exposes a hard bottom edge.
 * - For tall `< 0.7f` clips, preserves the untrimmed bottom and exact
 *   `(heroHeightPx * heroFadeFraction / rawBottomPx)` dissolve height.
 */
internal fun computePortraitCanvasFade(
    aspect: Float,
    viewWidthPx: Float,
    viewHeightPx: Float,
    heroHeightPx: Float,
    heroFadeFraction: Float,
    @Suppress("UNUSED_PARAMETER") compactPortrait: Boolean = false,
): PortraitCanvasFade {
    if (aspect <= 0f || aspect >= 1f || viewWidthPx <= 0f || viewHeightPx <= 0f) {
        return PortraitCanvasFade(fadeEndPx = 0f, fadeFraction = 0f, trimmed = false)
    }
    val viewAspect = viewWidthPx / viewHeightPx
    val rawBottomPx = if (aspect >= viewAspect) viewWidthPx / aspect else viewHeightPx
    val trimmed = aspect >= PORTRAIT_SCRIM_MAX_ASPECT && heroHeightPx > 0f && rawBottomPx > heroHeightPx
    val fadeEndPx = if (trimmed) heroHeightPx else rawBottomPx
    // When trimmed (fadeEndPx == heroHeightPx), this simplifies to heroFadeFraction —
    // matching static full-bleed art pixel-for-pixel. When untrimmed on tall/narrow
    // screens (rawBottomPx < heroHeightPx), it preserves the full soft feather height
    // (heroHeightPx * heroFadeFraction) ending at rawBottomPx so a hard edge never appears.
    val fadeFraction = if (fadeEndPx > 0f) {
        (heroHeightPx * heroFadeFraction / fadeEndPx).coerceIn(0f, 1f)
    } else {
        0f
    }
    return PortraitCanvasFade(fadeEndPx = fadeEndPx, fadeFraction = fadeFraction, trimmed = trimmed)
}
