package com.music.bitchord.ui.components.glass

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.ui.effects.tactileCardPress
import com.music.bitchord.ui.player.PlayerSettings
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.settings.computeOnAccentArgb
import com.music.bitchord.ui.theme.LocalReChordOnAccent
import com.music.bitchord.ui.theme.isAmoledScheme
import com.music.bitchord.ui.theme.reChordAccentOr

/**
 * Pure resolved color tokens for [ReChordPrimaryButton].
 */
@Immutable
data class GlassButtonColors(
    val containerColor: Color,
    val contentColor: Color,
    val disabledContainerColor: Color,
    val disabledContentColor: Color,
)

/**
 * Resolves WCAG-AA accessible container and content colors for [ReChordPrimaryButton]
 * across Dark, Light, Monochrome, AMOLED, and custom accent palettes.
 */
fun resolvePrimaryButtonColors(
    accent: Color,
    onAccent: Color,
    error: Color,
    onError: Color,
    onSurface: Color,
    isAmoled: Boolean,
    destructive: Boolean = false,
    containerOverride: Color = Color.Unspecified,
    contentOverride: Color = Color.Unspecified,
    disabledContainerOverride: Color = Color.Unspecified,
    disabledContentOverride: Color = Color.Unspecified,
): GlassButtonColors {
    val container = when {
        containerOverride != Color.Unspecified -> containerOverride
        destructive -> error
        else -> accent
    }
    val content = when {
        contentOverride != Color.Unspecified -> contentOverride
        containerOverride != Color.Unspecified -> Color(computeOnAccentArgb(container.toArgb()))
        destructive -> if (onError != Color.Unspecified) onError else Color(computeOnAccentArgb(error.toArgb()))
        onAccent != Color.Unspecified -> onAccent
        else -> Color(computeOnAccentArgb(container.toArgb()))
    }
    val disabledContainer = when {
        disabledContainerOverride != Color.Unspecified -> disabledContainerOverride
        isAmoled -> Color(0xFF1A1A1C)
        else -> onSurface.copy(alpha = 0.14f)
    }
    val disabledContent = if (disabledContentOverride != Color.Unspecified) {
        disabledContentOverride
    } else {
        onSurface.copy(alpha = 0.45f)
    }
    return GlassButtonColors(
        containerColor = container,
        contentColor = content,
        disabledContainerColor = disabledContainer,
        disabledContentColor = disabledContent,
    )
}

/**
 * Resolves foreground color for [ReChordGlassButton] (frosted secondary action pill).
 */
fun resolveGlassButtonContentColor(
    onSurface: Color,
    error: Color,
    destructive: Boolean = false,
    contentOverride: Color = Color.Unspecified,
): Color = when {
    contentOverride != Color.Unspecified -> contentOverride
    destructive -> error
    else -> onSurface
}

/**
 * Resolves foreground color for [ReChordTextButton] (borderless dialog/toolbar action).
 */
fun resolveTextButtonContentColor(
    accent: Color,
    error: Color,
    destructive: Boolean = false,
    contentOverride: Color = Color.Unspecified,
): Color = when {
    contentOverride != Color.Unspecified -> contentOverride
    destructive -> error
    else -> accent
}

/**
 * Single source of truth for filled primary pill buttons across ReChord.
 *
 * Replaces stock Material [androidx.compose.material3.Button] with an accent-filled pill
 * honoring Monochrome, Dynamic, AMOLED, and WCAG-AA foreground contrast.
 */
@Composable
fun ReChordPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    destructive: Boolean = false,
    shape: Shape = CircleShape,
    minWidth: Dp = 48.dp,
    minHeight: Dp = 48.dp,
    maxLines: Int = 1,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
    textStyle: TextStyle? = null,
    containerColor: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
    disabledContainerColor: Color = Color.Unspecified,
    disabledContentColor: Color = Color.Unspecified,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val isAmoled = scheme.isAmoledScheme()
    val accent = reChordAccentOr(scheme.primary)
    val onAccent = LocalReChordOnAccent.current
    val resolved = resolvePrimaryButtonColors(
        accent = accent,
        onAccent = onAccent,
        error = scheme.error,
        onError = scheme.onError,
        onSurface = scheme.onSurface,
        isAmoled = isAmoled,
        destructive = destructive,
        containerOverride = containerColor,
        contentOverride = contentColor,
        disabledContainerOverride = disabledContainerColor,
        disabledContentOverride = disabledContentColor,
    )
    val activeStyle = enabled || loading
    val bg = when {
        loading -> resolved.containerColor.copy(alpha = 0.85f)
        enabled -> resolved.containerColor
        else -> resolved.disabledContainerColor
    }
    val fg = if (activeStyle) resolved.contentColor else resolved.disabledContentColor
    val disabledBorder = if (!activeStyle && isAmoled && disabledContainerColor == Color.Unspecified) {
        Modifier.border(0.75.dp, scheme.outline.copy(alpha = 0.5f), shape)
    } else {
        Modifier
    }

    val interactionSource = remember { MutableInteractionSource() }
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()

    Row(
        modifier = modifier
            .defaultMinSize(minWidth = minWidth, minHeight = minHeight)
            .tactileCardPress(interactionSource, reduceAnimation, pressedScale = 0.96f)
            .clip(shape)
            .background(bg, shape)
            .then(disabledBorder)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled && !loading,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = fg,
                )
                Spacer(Modifier.width(8.dp))
            } else if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = textStyle ?: MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = fg,
                textAlign = TextAlign.Center,
                maxLines = maxLines,
                softWrap = maxLines > 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Single source of truth for secondary frosted glass action pills across ReChord.
 *
 * Replaces stock Material [androidx.compose.material3.OutlinedButton] and hand-rolled glass
 * button rows with a unified translucent glass pill (crisp bordered fallback in AMOLED/Solid).
 */
@Composable
fun ReChordGlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    destructive: Boolean = false,
    shape: Shape = CircleShape,
    minWidth: Dp = 48.dp,
    minHeight: Dp = 48.dp,
    maxLines: Int = 1,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
    textStyle: TextStyle? = null,
    contentColor: Color = Color.Unspecified,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val baseSpec = rememberGlassSurfaceSpec(role = GlassSurfaceRole.CARD)
    val spec = if (destructive) {
        baseSpec.copy(
            borderColor = scheme.error.copy(alpha = if (baseSpec.isGlassActive) 0.50f else 0.65f),
            borderWidthDp = 1.0f,
        )
    } else {
        baseSpec
    }
    val fg = resolveGlassButtonContentColor(
        onSurface = scheme.onSurface,
        error = scheme.error,
        destructive = destructive,
        contentOverride = contentColor,
    )
    val activeStyle = enabled || loading
    val interactionSource = remember { MutableInteractionSource() }
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()

    Row(
        modifier = modifier
            .defaultMinSize(minWidth = minWidth, minHeight = minHeight)
            .tactileCardPress(interactionSource, reduceAnimation, pressedScale = 0.96f)
            .alpha(if (activeStyle) 1f else 0.45f)
            .applyGlassSurfaceSpec(shape = shape, spec = spec, includeLiquidRim = false)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled && !loading,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = fg,
                )
                Spacer(Modifier.width(8.dp))
            } else if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = textStyle ?: MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                color = fg,
                textAlign = TextAlign.Center,
                maxLines = maxLines,
                softWrap = maxLines > 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Single source of truth for borderless text buttons inside dialogs, alerts, and toolbars.
 *
 * Replaces stock Material [androidx.compose.material3.TextButton] with guaranteed `>= 48.dp`
 * touch target, single-line ellipsis, and consistent accent/destructive styling.
 */
@Composable
fun ReChordTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    destructive: Boolean = false,
    minWidth: Dp = 48.dp,
    minHeight: Dp = 48.dp,
    maxLines: Int = 1,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    textStyle: TextStyle? = null,
    contentColor: Color = Color.Unspecified,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val accent = reChordAccentOr(scheme.primary)
    val baseFg = resolveTextButtonContentColor(
        accent = accent,
        error = scheme.error,
        destructive = destructive,
        contentOverride = contentColor,
    )
    val activeStyle = enabled || loading
    val fg = if (activeStyle) baseFg else baseFg.copy(alpha = 0.42f)

    Row(
        modifier = modifier
            .defaultMinSize(minWidth = minWidth, minHeight = minHeight)
            .clip(CircleShape)
            .clickable(enabled = enabled && !loading, role = Role.Button, onClick = onClick)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = fg,
                )
                Spacer(Modifier.width(6.dp))
            } else if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text,
                style = textStyle ?: MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = fg,
                textAlign = TextAlign.Center,
                maxLines = maxLines,
                softWrap = maxLines > 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
