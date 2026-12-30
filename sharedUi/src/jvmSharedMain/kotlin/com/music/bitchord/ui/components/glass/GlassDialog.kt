package com.music.bitchord.ui.components.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.music.bitchord.ui.components.optimizedHazeEffect
import com.music.bitchord.ui.effects.LocalGraphicsEffects
import com.music.bitchord.ui.theme.isAmoledScheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials

/** Default corner shape shared across ReChord's unified glass dialogs and alerts. */
val GlassDialogShape: CornerBasedShape = RoundedCornerShape(24.dp)

/**
 * Single source of truth for custom own-window glass dialogs across ReChord.
 *
 * Wraps Compose [Dialog] with:
 * - Android 12+ hardware cross-window blur behind the dialog ([rememberApplyWindowGlassBlur]),
 * - unified translucent glass fill, top white specular sheen, hairline rim, and Liquid Glass
 *   edge highlight ([rechordGlassDialog]),
 * - safe-area + IME insets ([WindowInsets.safeDrawing]) so dialogs never clip under status/nav
 *   bars, display cutouts, or soft keyboards,
 * - Monochrome neutral frosted glass, AMOLED pure-black framing, and Reduce Dynamic Blur /
 *   Low Graphics solid fallbacks.
 */
@Composable
fun ReChordGlassDialogContainer(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
    shape: Shape = GlassDialogShape,
    outerPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    applySafeDrawing: Boolean = true,
    blurBehind: Boolean = true,
    blurRadiusDp: Float = 18f,
    cardModifier: BoxWithConstraintsScope.() -> Modifier = {
        val cappedMax = minOf(maxWidth, 520.dp)
        Modifier
            .widthIn(min = minOf(280.dp, cappedMax), max = cappedMax)
            .fillMaxWidth()
            .heightIn(max = maxHeight)
    },
    content: @Composable BoxWithConstraintsScope.() -> Unit,
) {
    val normalizedProps = normalizeGlassDialogProperties(properties)
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = normalizedProps,
    ) {
        val scheme = MaterialTheme.colorScheme
        val isAmoled = scheme.isAmoledScheme()
        val isDark = scheme.background.luminance() < 0.5f
        val dimAmount = resolveGlassDialogDimAmount(isDark = isDark, isAmoled = isAmoled)
        val windowBlurActive = rememberApplyWindowGlassBlur(
            enabled = blurBehind,
            blurRadiusDp = blurRadiusDp,
            dimAmount = dimAmount,
        )

        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                .pointerInput(normalizedProps.dismissOnClickOutside, onDismissRequest) {
                    if (normalizedProps.dismissOnClickOutside) {
                        detectTapGestures(onTap = { onDismissRequest() })
                    }
                }
                .then(if (applySafeDrawing) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
                .padding(outerPadding),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = cardModifier()
                    .rechordGlassDialog(shape = shape, windowBlurActive = windowBlurActive)
                    // Absorb taps on empty card areas without adding clickable semantics to TalkBack.
                    .pointerInput(Unit) { detectTapGestures(onTap = {}) },
            ) {
                CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
                    this@BoxWithConstraints.content()
                }
            }
        }
    }
}

/**
 * Single source of truth replacing Material 3 `AlertDialog` across ReChord.
 *
 * Keeps the familiar slot API (`icon`, `title`, `text`, `confirmButton`, `dismissButton`) while
 * rendering on [ReChordGlassDialogContainer] with a pinned header/footer, scrollable body,
 * keyboard/cutout safety, and `FlowRow` action wrapping for narrow screens and large font scales.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReChordGlassAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = GlassDialogShape,
    titleContentColor: Color = Color.Unspecified,
    textContentColor: Color = Color.Unspecified,
    iconContentColor: Color = Color.Unspecified,
    properties: DialogProperties = DialogProperties(),
    blurBehind: Boolean = true,
    scrollableText: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val resolvedIconColor = if (iconContentColor != Color.Unspecified) iconContentColor else scheme.secondary
    val resolvedTitleColor = if (titleContentColor != Color.Unspecified) titleContentColor else scheme.onSurface
    val resolvedTextColor = if (textContentColor != Color.Unspecified) textContentColor else scheme.onSurfaceVariant

    ReChordGlassDialogContainer(
        onDismissRequest = onDismissRequest,
        properties = properties,
        shape = shape,
        blurBehind = blurBehind,
        cardModifier = {
            val cappedMax = minOf(maxWidth, 440.dp)
            Modifier
                .widthIn(min = minOf(280.dp, cappedMax), max = cappedMax)
                .fillMaxWidth()
                .heightIn(max = maxHeight)
        },
    ) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CompositionLocalProvider(LocalContentColor provides resolvedIconColor) {
                        icon()
                    }
                }
            }
            if (title != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = if (text != null) 12.dp else 4.dp),
                    contentAlignment = if (icon != null) Alignment.Center else Alignment.CenterStart,
                ) {
                    CompositionLocalProvider(LocalContentColor provides resolvedTitleColor) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                            title()
                        }
                    }
                }
            }
            if (text != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .then(if (scrollableText) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                ) {
                    CompositionLocalProvider(LocalContentColor provides resolvedTextColor) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                            text()
                        }
                    }
                }
            }
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
    }
}

/**
 * Single source of truth for in-window Haze frosted dialogs and alerts
 * (`AccountAlerts`, `AccountChannelDialog`, `AccountProfileSelector`, `LyricsSourcesDialog`,
 * `TranslationLanguageDialog`, `UpdateAvailableDialog`, `SpotifyImportAlert`).
 *
 * - When [inOwnWindow] is `true` or [hazeState] is `null`, opens [ReChordGlassDialogContainer]
 *   so own-window alerts get Android 12+ cross-window hardware glass blur instead of a flat slab
 *   (in this mode the platform dialog window handles scrim dimming and centering, so [scrimColor]
 *   and [contentAlignment] only apply to the in-window overlay branch).
 * - When hosted in-window with [hazeState], applies [optimizedHazeEffect] (`HazeMaterials.regular`)
 *   layered with [GlassSurface.kt]'s unified top specular sheen, hairline border, and directional
 *   Liquid Glass rim — honoring Monochrome neutral glass, AMOLED `#000000`, and Reduce Dynamic Blur.
 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
fun ReChordGlassOverlayDialog(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    inOwnWindow: Boolean = false,
    shape: Shape = GlassDialogShape,
    scrimColor: Color = Color.Unspecified,
    contentAlignment: Alignment = Alignment.Center,
    outerPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    scrollable: Boolean = true,
    cardModifier: BoxWithConstraintsScope.() -> Modifier = {
        val cappedMax = minOf(maxWidth, 400.dp)
        val targetWidth = (maxWidth * 0.90f).coerceIn(minOf(270.dp, cappedMax), cappedMax)
        Modifier
            .width(targetWidth)
            .heightIn(max = minOf(maxHeight, 600.dp))
    },
    content: @Composable ColumnScope.() -> Unit,
) {
    if (inOwnWindow || hazeState == null) {
        ReChordGlassDialogContainer(
            onDismissRequest = onDismiss,
            modifier = modifier,
            shape = shape,
            outerPadding = outerPadding,
            cardModifier = cardModifier,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                content = content,
            )
        }
        return
    }

    val scheme = MaterialTheme.colorScheme
    val isAmoled = scheme.isAmoledScheme()
    val isDark = scheme.background.luminance() < 0.5f
    val effects = LocalGraphicsEffects.current
    val resolvedScrim = if (scrimColor != Color.Unspecified) {
        scrimColor
    } else {
        Color.Black.copy(alpha = resolveGlassDialogDimAmount(isDark = isDark, isAmoled = isAmoled))
    }
    val spec = rememberGlassSurfaceSpec(
        role = GlassSurfaceRole.DIALOG,
        windowBlurActive = effects.blur,
    )
    val useHaze = spec.isGlassActive && effects.blur
    val rimDecorator = if (spec.isGlassActive) LocalGlassRimDecorator.current else null

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(resolvedScrim)
            .pointerInput(onDismiss) {
                detectTapGestures(onTap = { onDismiss() })
            }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(outerPadding),
        contentAlignment = contentAlignment,
    ) {
        val surfaceModifier = if (useHaze) {
            val base = Modifier
                .clip(shape)
                .optimizedHazeEffect(
                    state = hazeState,
                    style = HazeMaterials.regular(scheme.surface),
                )
                .glassTopSheen(spec)
                .then(
                    if (spec.borderWidthDp > 0f && spec.borderColor.alpha > 0.001f) {
                        Modifier.border(spec.borderWidthDp.dp, spec.borderColor, shape)
                    } else {
                        Modifier
                    },
                )
            if (rimDecorator != null && shape is CornerBasedShape) {
                rimDecorator.apply(base, shape)
            } else {
                base
            }
        } else {
            Modifier.applyGlassSurfaceSpec(
                shape = shape,
                spec = spec,
                includeLiquidRim = false,
            )
        }

        Column(
            modifier = cardModifier()
                .then(surfaceModifier)
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                // Absorb taps on empty card space without adding clickable semantics to TalkBack.
                .pointerInput(Unit) { detectTapGestures(onTap = {}) },
        ) {
            CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
                content()
            }
        }
    }
}
