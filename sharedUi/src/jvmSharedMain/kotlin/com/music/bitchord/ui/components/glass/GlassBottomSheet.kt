package com.music.bitchord.ui.components.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetDefaults
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Single source of truth for all non-NowPlaying modal bottom sheets in ReChord.
 *
 * Wraps Material 3 [ModalBottomSheet] with:
 * - Android 12+ hardware cross-window blur behind the sheet ([rememberApplyWindowGlassBlur]),
 * - unified translucent glass fill, top white specular sheen, hairline border, and directional
 *   Liquid Glass rim ([rechordGlassSheet]),
 * - Monochrome neutral frosted glass, AMOLED pure-black framing, and Reduce Dynamic Blur /
 *   Low Graphics solid fallbacks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReChordGlassModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    shape: Shape = GlassSheetShape,
    scrimColor: Color = Color.Unspecified,
    dragHandle: (@Composable () -> Unit)? = { ReChordGlassSheetDragHandle() },
    contentWindowInsets: @Composable () -> WindowInsets = { BottomSheetDefaults.windowInsets },
    properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties,
    blurBehind: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val resolvedScrim = if (scrimColor != Color.Unspecified) {
        scrimColor
    } else {
        Color.Black.copy(alpha = if (isDark) 0.36f else 0.24f)
    }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        sheetMaxWidth = sheetMaxWidth,
        shape = shape,
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        scrimColor = resolvedScrim,
        dragHandle = null,
        // Apply caller insets AFTER painting the glass surface so navigation-bar and
        // display-cutout areas behind the sheet stay frosted instead of showing a transparent gap.
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        properties = properties,
    ) {
        val windowBlurActive = rememberApplyWindowGlassBlur(
            enabled = blurBehind,
            blurRadiusDp = 14f,
            dimAmount = null,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .rechordGlassSheet(shape = shape, windowBlurActive = windowBlurActive)
                .windowInsetsPadding(contentWindowInsets()),
        ) {
            if (dragHandle != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {
                            dismiss {
                                scope.launch { sheetState.hide() }.invokeOnCompletion {
                                    if (!sheetState.isVisible) onDismissRequest()
                                }
                                true
                            }
                            if (sheetState.currentValue == SheetValue.PartiallyExpanded) {
                                expand {
                                    scope.launch { sheetState.expand() }
                                    true
                                }
                            } else if (sheetState.hasPartiallyExpandedState) {
                                collapse {
                                    scope.launch { sheetState.partialExpand() }
                                    true
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    dragHandle()
                }
            }
            content()
        }
    }
}

/**
 * Subtle translucent glass drag indicator pill centered at the top of a bottom sheet.
 * Delegates to [BottomSheetDefaults.DragHandle] so Material 3's built-in localized
 * TalkBack description is preserved without duplicating string resources.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReChordGlassSheetDragHandle(
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val handleColor = if (isDark) {
        Color.White.copy(alpha = 0.28f)
    } else {
        Color.Black.copy(alpha = 0.20f)
    }
    BottomSheetDefaults.DragHandle(
        modifier = modifier,
        width = 36.dp,
        height = 4.dp,
        shape = CircleShape,
        color = handleColor,
    )
}
