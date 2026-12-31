package com.music.bitchord.ui.components.glass

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.ui.theme.LocalReChordOnAccent
import com.music.bitchord.ui.theme.isAmoledScheme
import com.music.bitchord.ui.theme.reChordAccentOr

/**
 * Single source of truth for glass text inputs inside bottom sheets, dialogs, and editors.
 *
 * Replaces stock Material [androidx.compose.material3.OutlinedTextField] slabs with a soft
 * translucent glass field whose hairline rim brightens smoothly when focused.
 */
@Composable
fun ReChordGlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    isPassword: Boolean = false,
    isError: Boolean = false,
    errorText: String? = null,
    supportingText: (@Composable () -> Unit)? = null,
    prefix: String? = null,
    textStyle: TextStyle? = null,
    shape: CornerBasedShape = RoundedCornerShape(14.dp),
    minHeight: Dp = 48.dp,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val scheme = MaterialTheme.colorScheme
    val accent = reChordAccentOr(scheme.primary)
    val safeMinLines = if (singleLine) 1 else minLines.coerceAtLeast(1)
    val safeMaxLines = if (singleLine) 1 else maxLines.coerceAtLeast(safeMinLines)
    val baseInputSpec = rememberGlassSurfaceSpec(
        role = GlassSurfaceRole.INPUT,
        focused = focused,
    )
    val inputSpec = if (isError) {
        baseInputSpec.copy(
            borderColor = scheme.error,
            borderWidthDp = 1.25f,
        )
    } else {
        baseInputSpec
    }
    val resolvedTextStyle = (textStyle ?: MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp)).copy(
        color = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.5f),
    )

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                if (isError) {
                    error(errorText.orEmpty())
                }
            },
        enabled = enabled,
        singleLine = singleLine,
        minLines = safeMinLines,
        maxLines = safeMaxLines,
        interactionSource = interactionSource,
        textStyle = resolvedTextStyle,
        cursorBrush = SolidColor(if (isError) scheme.error else accent),
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        decorationBox = { innerTextField ->
            GlassTextFieldFrame(
                isEmpty = value.isEmpty(),
                placeholder = placeholder,
                label = label,
                focused = focused,
                singleLine = singleLine,
                safeMaxLines = safeMaxLines,
                isError = isError,
                errorText = errorText,
                supportingText = supportingText,
                prefix = prefix,
                shape = shape,
                minHeight = minHeight,
                inputSpec = inputSpec,
                accent = accent,
                leadingIcon = leadingIcon,
                trailingIcon = trailingIcon,
                innerTextField = innerTextField,
            )
        },
    )
}

/**
 * [TextFieldValue] overload of [ReChordGlassTextField] preserving cursor selection and
 * custom typography (such as monospace path templates with tap-to-insert tags).
 */
@Composable
fun ReChordGlassTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    isPassword: Boolean = false,
    isError: Boolean = false,
    errorText: String? = null,
    supportingText: (@Composable () -> Unit)? = null,
    prefix: String? = null,
    textStyle: TextStyle? = null,
    shape: CornerBasedShape = RoundedCornerShape(14.dp),
    minHeight: Dp = 48.dp,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val scheme = MaterialTheme.colorScheme
    val accent = reChordAccentOr(scheme.primary)
    val safeMinLines = if (singleLine) 1 else minLines.coerceAtLeast(1)
    val safeMaxLines = if (singleLine) 1 else maxLines.coerceAtLeast(safeMinLines)
    val baseInputSpec = rememberGlassSurfaceSpec(
        role = GlassSurfaceRole.INPUT,
        focused = focused,
    )
    val inputSpec = if (isError) {
        baseInputSpec.copy(
            borderColor = scheme.error,
            borderWidthDp = 1.25f,
        )
    } else {
        baseInputSpec
    }
    val resolvedTextStyle = (textStyle ?: MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp)).copy(
        color = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.5f),
    )

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                if (isError) {
                    error(errorText.orEmpty())
                }
            },
        enabled = enabled,
        singleLine = singleLine,
        minLines = safeMinLines,
        maxLines = safeMaxLines,
        interactionSource = interactionSource,
        textStyle = resolvedTextStyle,
        cursorBrush = SolidColor(if (isError) scheme.error else accent),
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        decorationBox = { innerTextField ->
            GlassTextFieldFrame(
                isEmpty = value.text.isEmpty(),
                placeholder = placeholder,
                label = label,
                focused = focused,
                singleLine = singleLine,
                safeMaxLines = safeMaxLines,
                isError = isError,
                errorText = errorText,
                supportingText = supportingText,
                prefix = prefix,
                shape = shape,
                minHeight = minHeight,
                inputSpec = inputSpec,
                accent = accent,
                leadingIcon = leadingIcon,
                trailingIcon = trailingIcon,
                innerTextField = innerTextField,
            )
        },
    )
}

@Composable
private fun GlassTextFieldFrame(
    isEmpty: Boolean,
    placeholder: String,
    label: String?,
    focused: Boolean,
    singleLine: Boolean,
    safeMaxLines: Int,
    isError: Boolean,
    errorText: String?,
    supportingText: (@Composable () -> Unit)?,
    prefix: String?,
    shape: CornerBasedShape,
    minHeight: Dp,
    inputSpec: GlassSurfaceSpec,
    accent: Color,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    innerTextField: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    // Place label, glass frame, icons, and placeholder inside decorationBox so the
    // entire visible field focuses on tap and TalkBack associates them with the input.
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = when {
                    isError -> scheme.error
                    focused -> accent
                    else -> scheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .applyGlassSurfaceSpec(shape = shape, spec = inputSpec, includeLiquidRim = false)
                .padding(
                    start = if (leadingIcon != null) 12.dp else 14.dp,
                    end = if (trailingIcon != null) 4.dp else 14.dp,
                ),
            verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
        ) {
            if (leadingIcon != null) {
                CompositionLocalProvider(LocalContentColor provides scheme.onSurfaceVariant) {
                    leadingIcon()
                }
                Spacer(Modifier.width(10.dp))
            }
            if (!prefix.isNullOrEmpty()) {
                Text(
                    text = prefix,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = if (singleLine) 0.dp else 10.dp, end = 2.dp),
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 10.dp),
                contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
            ) {
                if (isEmpty && placeholder.isNotEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                        color = scheme.onSurfaceVariant,
                        maxLines = if (singleLine) 1 else safeMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
            if (trailingIcon != null) {
                Spacer(Modifier.width(4.dp))
                CompositionLocalProvider(LocalContentColor provides scheme.onSurfaceVariant) {
                    trailingIcon()
                }
            }
        }
        if (isError && !errorText.isNullOrBlank()) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.error,
                modifier = Modifier
                    .padding(start = 4.dp, top = 6.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        } else if (supportingText != null) {
            Box(modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp)) {
                CompositionLocalProvider(LocalContentColor provides scheme.onSurfaceVariant) {
                    supportingText()
                }
            }
        }
    }
}

/**
 * Single source of truth for selectable glass filter, category, and preset chips.
 *
 * Uses translucent frosted glass (tinted in colored themes, neutral frosted white/black in
 * Monochrome) with guaranteed WCAG-AA label contrast across Dark, Light, AMOLED, and solid fallbacks.
 */
@Composable
fun ReChordGlassChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.RadioButton,
    minHeight: Dp = 40.dp,
    horizontalPadding: Dp = 14.dp,
    verticalPadding: Dp = 8.dp,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val isAmoled = scheme.isAmoledScheme()
    val liveOnAccent = LocalReChordOnAccent.current
    val resolvedOnPrimary = if (liveOnAccent != Color.Unspecified) liveOnAccent else scheme.onPrimary
    val spec = rememberGlassSurfaceSpec(
        role = GlassSurfaceRole.CHIP,
        selected = selected,
    )
    val contentColor = resolveGlassChipContentColor(
        spec = spec,
        selected = selected,
        isAmoled = isAmoled,
        onSurface = scheme.onSurface,
        onPrimary = resolvedOnPrimary,
    )
    val chipShape = RoundedCornerShape(999.dp)

    Row(
        modifier = modifier
            .heightIn(min = minHeight)
            .applyGlassSurfaceSpec(shape = chipShape, spec = spec, includeLiquidRim = false)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = role,
                onClick = onClick,
            )
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                leadingIcon()
            }
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            color = if (enabled) contentColor else contentColor.copy(alpha = 0.45f),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
