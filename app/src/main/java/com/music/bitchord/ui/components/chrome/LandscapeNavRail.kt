package com.music.bitchord.ui.components.chrome

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.optimizedHazeEffect
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.theme.LocalAccentStyle
import com.music.bitchord.ui.theme.LocalReChordAccent
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import kotlin.math.abs
import kotlin.math.roundToInt

/** Width of the floating vertical glass navigation rail in landscape mode. */
internal val LANDSCAPE_RAIL_WIDTH: Dp = 70.dp

/** Outer start margin between start safe inset and the floating glass rail. */
internal val LANDSCAPE_RAIL_OUTER_MARGIN: Dp = 12.dp

/** Breathing room between the rail's end edge and page content. */
internal val LANDSCAPE_RAIL_CONTENT_GAP: Dp = 8.dp

/** Total horizontal start clearance reserved for the floating rail (excluding system start safe inset). */
internal val LANDSCAPE_RAIL_CLEARANCE: Dp =
    LANDSCAPE_RAIL_OUTER_MARGIN + LANDSCAPE_RAIL_WIDTH + LANDSCAPE_RAIL_CONTENT_GAP

/** Start-edge safe insets (cutout + side nav bar), deliberately excluding IME so keyboard never squishes the rail. */
internal val startSafeInsets: WindowInsets
    @Composable get() = WindowInsets.navigationBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Start)

/** End-edge safe insets (cutout + side nav bar) for pages whose start edge is already cleared by the rail. */
internal val endSafeInsets: WindowInsets
    @Composable get() = WindowInsets.navigationBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.End)

/**
 * Provides the active floating start rail clearance (`0.dp` when no rail is shown) so screens that
 * paint their own full-bleed artwork wash behind the rail (Detail, Local Music) can keep their
 * backdrop edge-to-edge while offsetting only their inner content cleanly past the rail.
 */
internal val LocalStartRailClearance = staticCompositionLocalOf { 0.dp }

private val RAIL_PILL_SHAPE = RoundedCornerShape(28.dp)
private val RAIL_INDICATOR_SHAPE = RoundedCornerShape(24.dp)
private val RAIL_ICON_SIZE = 22.dp
private val RAIL_ITEM_GAP = 4.dp
private val RAIL_LABELED_VERTICAL_PADDING = 7.dp
private val RAIL_COMPACT_VERTICAL_PADDING = 10.dp

/**
 * Pure check deciding whether [LandscapeNavRail] can comfortably display 1-line text labels below
 * each icon without clipping the bottom tab on short DAPs or enlarged Android system font scales.
 */
internal fun shouldShowRailLabels(
    availableHeightDp: Float,
    tabCount: Int,
    fontScale: Float,
): Boolean {
    if (!availableHeightDp.isFinite() || availableHeightDp <= 0f || tabCount <= 0) return false
    val safeFontScale = fontScale.coerceIn(0.8f, 2.5f)
    // Each labeled item ≈ 22dp icon + 1dp gap + (12dp * fontScale) label + 14dp vertical padding.
    val perTabDp = 37f + 12f * safeFontScale
    val requiredDp = perTabDp * tabCount + (tabCount - 1) * 4f + 12f
    return availableHeightDp >= requiredDp
}

/**
 * Floating vertical glass navigation rail for landscape phones, DAPs, Car head units, and wide
 * landscape tablets. Vertical mirror of [FloatingBottomBar]: shares Liquid Glass / Haze / solid
 * material, [GlassSpring] liquid stretch-and-squash indicator, drag-to-scrub haptics, and
 * active-tab tap-to-scroll-to-top.
 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
internal fun LandscapeNavRail(
    tabs: List<BottomTab>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    onActiveTabTap: () -> Unit = {},
) {
    if (tabs.isEmpty()) return

    val container = MaterialTheme.colorScheme.surface
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val useGlass = LocalLiquidGlassEnabled.current && isGlassSupported()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val glassSpec: AnimationSpec<Float> = if (reduceAnimation) snap() else GlassSpring

    val haptics = rememberHaptics()
    val density = LocalDensity.current
    val currentSelectedIndex by rememberUpdatedState(selectedIndex.coerceIn(0, tabs.lastIndex))
    val currentLastIndex by rememberUpdatedState(tabs.lastIndex)
    val currentOnTabSelected by rememberUpdatedState(onTabSelected)

    val topClearance = topBarHeight() + 6.dp
    val bottomClearance = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 10.dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .windowInsetsPadding(startSafeInsets)
            .padding(start = LANDSCAPE_RAIL_OUTER_MARGIN, top = topClearance, bottom = bottomClearance),
        contentAlignment = Alignment.CenterStart,
    ) {
        val showLabels = shouldShowRailLabels(
            availableHeightDp = maxHeight.value,
            tabCount = tabs.size,
            fontScale = density.fontScale,
        )

        var dragOffset by remember { mutableFloatStateOf(0f) }
        var colSize by remember { mutableStateOf(IntSize.Zero) }
        val gapPx = with(density) { RAIL_ITEM_GAP.toPx() }
        val n = tabs.size

        val tabHeightPx = if (colSize.height > 0 && n > 0) {
            (colSize.height - gapPx * (n - 1)) / n
        } else 0f
        val tabStepPx = if (colSize.height > 0 && n > 0) {
            (colSize.height + gapPx) / n
        } else 0f
        val currentTabStepPx by rememberUpdatedState(tabStepPx)

        val clampedIndex = selectedIndex.coerceIn(0, tabs.lastIndex)
        val pillTargetPx = if (tabStepPx > 0f) {
            clampedIndex * tabStepPx + dragOffset
        } else 0f

        val animatedPillOffset by animateFloatAsState(
            targetValue = pillTargetPx,
            animationSpec = glassSpec,
            label = "railPillOffset",
        )
        val lag = if (tabStepPx > 0f && !reduceAnimation) {
            (abs(pillTargetPx - animatedPillOffset) / tabStepPx).coerceIn(0f, 1f)
        } else {
            0f
        }

        var lastHapticTab by remember { mutableIntStateOf(clampedIndex) }
        LaunchedEffect(clampedIndex) {
            dragOffset = 0f
            lastHapticTab = clampedIndex
        }

        val isDark = container.luminance() <= 0.5f
        val accent = LocalReChordAccent.current
        val accentStyle = LocalAccentStyle.current
        val activeAccent = if (accent != Color.Unspecified && accentStyle != AccentStyle.MONOCHROME) {
            accent
        } else {
            null
        }
        val edgeColor = resolveGlassEdgeColor(accent, accentStyle, isDark)

        Box(
            modifier = Modifier
                .width(LANDSCAPE_RAIL_WIDTH)
                .clip(RAIL_PILL_SHAPE)
                .then(
                    if (reduceDynamicBlur) {
                        Modifier.background(container)
                    } else if (useGlass) {
                        Modifier.liquidGlass(shape = RAIL_PILL_SHAPE)
                    } else {
                        Modifier.optimizedHazeEffect(
                            state = hazeState,
                            style = HazeMaterials.regular(container),
                        )
                    },
                )
                .border(GLASS_EDGE_WIDTH, edgeColor, RAIL_PILL_SHAPE)
                .padding(PILL_INSET),
        ) {
            if (tabHeightPx > 0f && colSize.width > 0) {
                val baseGlassIndicator = glassIndicatorColor()
                val indicatorColor = when {
                    useGlass && activeAccent != null ->
                        resolveGlassIndicatorColor(baseGlassIndicator, activeAccent, accentStyle, isDark)
                    !useGlass && activeAccent != null ->
                        resolveSolidNavIndicatorColor(activeAccent, isDark)
                    else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                }
                Box(
                    modifier = Modifier
                        .width(with(density) { colSize.width.toDp() })
                        .height(with(density) { tabHeightPx.toDp() })
                        .graphicsLayer {
                            translationY = animatedPillOffset
                            scaleY = 1f + lag * STRETCH
                            scaleX = 1f - lag * STRETCH * SQUASH
                        }
                        .clip(RAIL_INDICATOR_SHAPE)
                        .background(indicatorColor),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { colSize = it }
                    .pointerInput(Unit) {
                        var totalDrag = 0f
                        var dragStartIndex = currentSelectedIndex
                        detectVerticalDragGestures(
                            onDragStart = {
                                totalDrag = 0f
                                dragStartIndex = currentSelectedIndex
                            },
                            onDragCancel = { dragOffset = 0f },
                            onDragEnd = {
                                val step = currentTabStepPx
                                if (step > 0f) {
                                    val absoluteIndexFloat = (dragStartIndex + totalDrag / step)
                                        .coerceIn(0f, currentLastIndex.toFloat())
                                    val newIndex = absoluteIndexFloat.roundToInt()
                                    if (newIndex != currentSelectedIndex) {
                                        currentOnTabSelected(newIndex)
                                    }
                                }
                                dragOffset = 0f
                            },
                            onVerticalDrag = { _, delta ->
                                val step = currentTabStepPx
                                if (step <= 0f) return@detectVerticalDragGestures
                                totalDrag += delta
                                val absoluteIndexFloat = (dragStartIndex + totalDrag / step)
                                    .coerceIn(0f, currentLastIndex.toFloat())
                                dragOffset = absoluteIndexFloat * step - currentSelectedIndex * step

                                val approxTab = absoluteIndexFloat.roundToInt()
                                if (approxTab != lastHapticTab) {
                                    haptics.play(Haptic.Tick)
                                    lastHapticTab = approxTab
                                }
                            },
                        )
                    },
                verticalArrangement = Arrangement.spacedBy(RAIL_ITEM_GAP),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val glassTint = glassContentColor()
                val selectedTint = if (useGlass) glassTint else activeAccent
                val unselectedTint = if (useGlass) glassTint.copy(alpha = 0.68f) else null
                tabs.forEachIndexed { index, tab ->
                    RailTabItem(
                        tab = tab,
                        selected = index == clampedIndex,
                        showLabel = showLabels,
                        glassSpec = glassSpec,
                        selectedTint = selectedTint,
                        unselectedTint = unselectedTint,
                        onClick = { onTabSelected(index) },
                        onActiveTabTap = onActiveTabTap,
                    )
                }
            }
        }
    }
}

@Composable
private fun RailTabItem(
    tab: BottomTab,
    selected: Boolean,
    showLabel: Boolean,
    glassSpec: AnimationSpec<Float>,
    onClick: () -> Unit,
    onActiveTabTap: () -> Unit,
    selectedTint: Color? = null,
    unselectedTint: Color? = null,
) {
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.08f else 1f,
        animationSpec = glassSpec,
        label = "railTabScale",
    )
    val haptics = rememberHaptics()
    val tint by animateColorAsState(
        targetValue = if (selected) {
            selectedTint ?: MaterialTheme.colorScheme.primary
        } else {
            unselectedTint ?: MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(200),
        label = "railTabTint",
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RAIL_INDICATOR_SHAPE)
            .semantics {
                role = Role.Tab
                this.selected = selected
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (selected) {
                    onActiveTabTap()
                } else {
                    haptics.play(Haptic.Select)
                }
                onClick()
            }
            .padding(
                horizontal = 3.dp,
                vertical = if (showLabel) RAIL_LABELED_VERTICAL_PADDING else RAIL_COMPACT_VERTICAL_PADDING,
            ),
    ) {
        Icon(
            imageVector = tab.icon,
            contentDescription = tab.label,
            tint = tint,
            modifier = Modifier
                .size(RAIL_ICON_SIZE)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        )
        if (showLabel) {
            Spacer(Modifier.height(TAB_ICON_LABEL_GAP))
            Text(
                text = tab.label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    letterSpacing = 0.2.sp,
                ),
                color = tint,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
