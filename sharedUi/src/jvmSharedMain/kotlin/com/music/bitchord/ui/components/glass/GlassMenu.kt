package com.music.bitchord.ui.components.glass

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.music.bitchord.ui.effects.castsShadows

/**
 * Single source of truth for dropdown menus in ReChord.
 *
 * Renders a rounded translucent glass menu surface with top specular sheen and hairline border
 * via [GlassSurfaceRole.MENU], falling back cleanly in AMOLED and Low Graphics / Reduce Dynamic Blur.
 */
@Composable
fun ReChordGlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    shape: Shape = RoundedCornerShape(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val spec = rememberGlassSurfaceSpec(role = GlassSurfaceRole.MENU)

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier.glassTopSheen(spec),
        offset = offset,
        scrollState = scrollState,
        properties = properties,
        shape = shape,
        containerColor = spec.fillColor,
        tonalElevation = 0.dp,
        // Avoid casting an inner dark shadow rectangle through translucent glass fill.
        shadowElevation = if (!spec.isGlassActive && castsShadows) 8.dp else 0.dp,
        border = if (spec.borderWidthDp > 0f && spec.borderColor.alpha > 0.001f) {
            BorderStroke(spec.borderWidthDp.dp, spec.borderColor)
        } else {
            null
        },
        content = content,
    )
}
