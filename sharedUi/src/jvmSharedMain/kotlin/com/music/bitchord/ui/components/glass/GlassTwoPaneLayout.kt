package com.music.bitchord.ui.components.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.ui.effects.LocalGraphicsEffects
import com.music.bitchord.ui.theme.isAmoledScheme

/**
 * Aspect-ratio (`width / height`) threshold above which ReChord treats a viewport as
 * landscape / foldable-square rather than tall portrait.
 *
 * - Standard phones (`390×844` = `0.46`), Fold narrow outer (`344×840` = `0.41`), and
 *   upright tall tablets (`800×1280` = `0.625`) stay cleanly below `0.82f` → [ReChordWindowClass.PORTRAIT].
 * - Samsung Galaxy Z Fold 6/7/8 unfolded inner screens (`690×820` = `0.84`, `707×823` = `0.86`,
 *   `740×810` = `0.91`) and Galaxy Z Flip outer cover screens (`360×374` = `0.96`, `412×412` = `1.00`)
 *   exceed `0.82f` and receive their dedicated adaptive layouts even when `width < height`.
 */
const val LANDSCAPE_ASPECT_TOLERANCE: Float = 0.82f

/** Minimum width in dp to split a screen into a dedicated 2-pane landscape layout. */
const val TWO_PANE_MIN_WIDTH_DP: Float = 600f

/** Minimum width in dp to show TabBar + MiniPlayer side by side in the bottom chrome. */
const val SIDE_BY_SIDE_CHROME_MIN_WIDTH_DP: Float = 560f

/** Minimum width in dp for compact side-by-side Now Playing (Galaxy Z Flip outer cover). */
const val COMPACT_PLAYER_MIN_WIDTH_DP: Float = 340f

/** Height ceiling below which windows use compact vertical spacing (phones/DAPs/Flip covers). */
const val COMPACT_HEIGHT_THRESHOLD_DP: Float = 480f

/**
 * Unified app-wide window geometry classification driving Now Playing, bottom chrome,
 * Home, Library, Detail, Settings, Equalizer, and Listen Together layouts.
 */
enum class ReChordWindowClass {
    /** Tall vertical phone, Fold narrow outer cover, or upright tall tablet. */
    PORTRAIT,

    /** Short square/wide compact window (Galaxy Z Flip outer cover, compact DAP < 600dp). */
    COMPACT_SHORT,

    /** Short wide window (landscape phone, wide DAP, Car head unit) supporting 2-pane splits. */
    TWO_PANE_COMPACT,

    /** Tall wide window (unfolded Samsung Z Fold inner, landscape tablet, large Car) with full-height 2-pane splits. */
    TWO_PANE_EXPANDED,
    ;

    /** True when main screens should split into dedicated 2-pane start + end layouts. */
    val isTwoPane: Boolean
        get() = this == TWO_PANE_COMPACT || this == TWO_PANE_EXPANDED

    /** True when Now Playing should use its side-by-side landscape layout instead of tall portrait. */
    val isLandscapePlayer: Boolean
        get() = this != PORTRAIT

    /** True when vertical height is tight and headers/controls should use compact vertical rhythm. */
    val isCompactHeight: Boolean
        get() = this == COMPACT_SHORT || this == TWO_PANE_COMPACT

    /** True when browsing grids/strips (e.g. Home Speed Dial) should use horizontal landscape density. */
    val useLandscapeDensity: Boolean
        get() = this != PORTRAIT
}

/**
 * Pure window-size classifier using [LANDSCAPE_ASPECT_TOLERANCE] (`0.82f`).
 * Guards against non-finite or non-positive dimensions by falling back to [ReChordWindowClass.PORTRAIT].
 */
fun resolveReChordWindowClass(
    maxWidthDp: Float,
    maxHeightDp: Float,
): ReChordWindowClass {
    if (!maxWidthDp.isFinite() || !maxHeightDp.isFinite() || maxWidthDp <= 0f || maxHeightDp <= 0f) {
        return ReChordWindowClass.PORTRAIT
    }
    val aspect = maxWidthDp / maxHeightDp
    if (aspect < LANDSCAPE_ASPECT_TOLERANCE && maxHeightDp >= COMPACT_HEIGHT_THRESHOLD_DP) {
        return ReChordWindowClass.PORTRAIT
    }
    if (maxWidthDp < TWO_PANE_MIN_WIDTH_DP) {
        return if (
            maxHeightDp < COMPACT_HEIGHT_THRESHOLD_DP &&
            maxWidthDp >= COMPACT_PLAYER_MIN_WIDTH_DP &&
            (aspect >= LANDSCAPE_ASPECT_TOLERANCE || maxHeightDp < 440f)
        ) {
            ReChordWindowClass.COMPACT_SHORT
        } else {
            ReChordWindowClass.PORTRAIT
        }
    }
    return if (maxHeightDp < COMPACT_HEIGHT_THRESHOLD_DP) {
        ReChordWindowClass.TWO_PANE_COMPACT
    } else {
        ReChordWindowClass.TWO_PANE_EXPANDED
    }
}

/** Pure resolver for Now Playing's side-by-side landscape layout across phones, Flips, Folds, DAPs, and tablets. */
fun resolveLandscapePlayerAvailable(
    maxWidthDp: Float,
    maxHeightDp: Float,
): Boolean = resolveReChordWindowClass(maxWidthDp, maxHeightDp).isLandscapePlayer

/** Pure resolver for side-by-side FloatingBottomBar + MiniPlayer chrome (`>= 560dp` and aspect `>= 0.82f`). */
fun resolveSideBySideChrome(
    maxWidthDp: Float,
    maxHeightDp: Float,
): Boolean = resolveReChordChromeMode(maxWidthDp, maxHeightDp) != ReChordChromeMode.BOTTOM_STACKED

/** Height ceiling below which wide screens relocate bottom pills into the left rail + top MiniPlayer. */
const val RAIL_CHROME_MAX_SHORT_HEIGHT_DP: Float = 560f

/** Width floor at which tall landscape tablets also adopt the left rail + top MiniPlayer. */
const val RAIL_CHROME_WIDE_TABLET_MIN_WIDTH_DP: Float = 840f

/**
 * Navigation & MiniPlayer chrome placement across ReChord form factors:
 * - [BOTTOM_STACKED]: Portrait phones, Fold narrow outer covers, upright tablets, and compact Flip outer covers (`< 560dp`).
 * - [BOTTOM_SIDE_BY_SIDE]: Tall-square unfolded Folds (`560–839dp` wide, `>= 560dp` tall, aspect `>= 0.82f`)
 *   where vertical height is abundant and full horizontal width keeps 2-pane splits roomy.
 * - [LEFT_RAIL_TOP_MINIPLAYER]: Short wide screens (landscape phones, DAPs, Car head units: `>= 560dp` wide, `< 560dp` tall)
 *   and wide landscape tablets (`>= 840dp` wide, aspect `>= 0.82f`), reclaiming bottom vertical height.
 */
enum class ReChordChromeMode {
    BOTTOM_STACKED,
    BOTTOM_SIDE_BY_SIDE,
    LEFT_RAIL_TOP_MINIPLAYER,
    ;

    /** True when navigation tabs live in the floating start rail and MiniPlayer docks in the top bar. */
    val usesLeftRail: Boolean
        get() = this == LEFT_RAIL_TOP_MINIPLAYER
}

/** Pure resolver for [ReChordChromeMode] with NaN/zero/negative guards. */
fun resolveReChordChromeMode(
    maxWidthDp: Float,
    maxHeightDp: Float,
): ReChordChromeMode {
    if (!maxWidthDp.isFinite() || !maxHeightDp.isFinite() || maxWidthDp <= 0f || maxHeightDp <= 0f) {
        return ReChordChromeMode.BOTTOM_STACKED
    }
    if (maxWidthDp < SIDE_BY_SIDE_CHROME_MIN_WIDTH_DP) {
        return ReChordChromeMode.BOTTOM_STACKED
    }
    val aspect = maxWidthDp / maxHeightDp
    if (aspect < LANDSCAPE_ASPECT_TOLERANCE && maxHeightDp >= COMPACT_HEIGHT_THRESHOLD_DP) {
        return ReChordChromeMode.BOTTOM_STACKED
    }
    return if (
        maxHeightDp < RAIL_CHROME_MAX_SHORT_HEIGHT_DP ||
        maxWidthDp >= RAIL_CHROME_WIDE_TABLET_MIN_WIDTH_DP
    ) {
        ReChordChromeMode.LEFT_RAIL_TOP_MINIPLAYER
    } else {
        ReChordChromeMode.BOTTOM_SIDE_BY_SIDE
    }
}

/**
 * Pure resolved two-pane geometry computed by [resolveTwoPaneLayoutSpec].
 */
@Immutable
data class TwoPaneLayoutSpec(
    val isTwoPane: Boolean,
    val windowClass: ReChordWindowClass,
    val startWidthDp: Float,
    val endWidthDp: Float,
)

/**
 * Computes deterministic start/end pane widths for [ReChordTwoPaneLayout].
 */
fun resolveTwoPaneLayoutSpec(
    maxWidthDp: Float,
    maxHeightDp: Float,
    startFraction: Float = 0.36f,
    minStartDp: Float = 240f,
    maxStartDp: Float = 340f,
    dividerWidthDp: Float = 1f,
    forceTwoPane: Boolean? = null,
): TwoPaneLayoutSpec {
    val windowClass = resolveReChordWindowClass(maxWidthDp, maxHeightDp)
    val shouldSplit = forceTwoPane ?: windowClass.isTwoPane
    if (!shouldSplit || !maxWidthDp.isFinite() || maxWidthDp <= 0f) {
        return TwoPaneLayoutSpec(
            isTwoPane = false,
            windowClass = windowClass,
            startWidthDp = if (maxWidthDp.isFinite() && maxWidthDp > 0f) maxWidthDp else 0f,
            endWidthDp = 0f,
        )
    }
    val safeFraction = if (startFraction.isFinite()) startFraction.coerceIn(0.25f, 0.50f) else 0.36f
    val safeDivider = if (dividerWidthDp.isFinite()) dividerWidthDp.coerceAtLeast(0f) else 1f
    val effectiveMinStart = if (maxWidthDp < 680f) minOf(minStartDp, 220f) else minStartDp
    val cappedMax = maxStartDp.coerceAtLeast(effectiveMinStart).coerceAtMost(maxWidthDp * 0.50f)
    val startWidth = (maxWidthDp * safeFraction).coerceIn(effectiveMinStart.coerceAtMost(cappedMax), cappedMax)
    val endWidth = (maxWidthDp - startWidth - safeDivider).coerceAtLeast(0f)
    return TwoPaneLayoutSpec(
        isTwoPane = true,
        windowClass = windowClass,
        startWidthDp = startWidth,
        endWidthDp = endWidth,
    )
}

/**
 * Single source of truth for ReChord's dedicated 2-pane landscape & unfolded-foldable layouts.
 *
 * Automatically measures actual window/pane constraints via [BoxWithConstraints], honors RTL
 * direction via [Row], draws a subtle frosted glass hairline divider, and delegates cleanly to
 * [singlePane] on portrait phones and compact Flip covers.
 */
@Composable
fun ReChordTwoPaneLayout(
    modifier: Modifier = Modifier,
    startFraction: Float = 0.36f,
    minStartDp: Dp = 240.dp,
    maxStartDp: Dp = 340.dp,
    showDivider: Boolean = true,
    forceTwoPane: Boolean? = null,
    singlePane: @Composable (ReChordWindowClass) -> Unit,
    startPane: @Composable (TwoPaneLayoutSpec) -> Unit,
    endPane: @Composable (TwoPaneLayoutSpec) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val isAmoled = scheme.isAmoledScheme()
    val isDark = scheme.background.luminance() < 0.5f
    val glassActive = !isAmoled && LocalGraphicsEffects.current.ambientChrome && LocalGlassBlurAllowed.current
    val dividerColor = when {
        glassActive && isDark -> Color.White.copy(alpha = 0.10f)
        glassActive -> Color.Black.copy(alpha = 0.08f)
        else -> scheme.outline.copy(alpha = 0.32f)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val spec = resolveTwoPaneLayoutSpec(
            maxWidthDp = maxWidth.value,
            maxHeightDp = maxHeight.value,
            startFraction = startFraction,
            minStartDp = minStartDp.value,
            maxStartDp = maxStartDp.value,
            dividerWidthDp = if (showDivider) 1f else 0f,
            forceTwoPane = forceTwoPane,
        )
        if (!spec.isTwoPane) {
            singlePane(spec.windowClass)
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .width(spec.startWidthDp.dp)
                        .fillMaxHeight(),
                ) {
                    startPane(spec)
                }
                if (showDivider) {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(dividerColor),
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    endPane(spec)
                }
            }
        }
    }
}
