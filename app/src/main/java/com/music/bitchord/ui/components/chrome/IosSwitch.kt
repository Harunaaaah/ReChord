package com.music.bitchord.ui.components.chrome

import androidx.compose.material3.SwitchColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.music.bitchord.data.settings.AccentStyle

/** Delegates to `:sharedUi`'s single-source-of-truth [com.music.bitchord.ui.components.glass.IosSwitchThumbColor]. */
internal val IosSwitchThumbColor: Color
    get() = com.music.bitchord.ui.components.glass.IosSwitchThumbColor

/** Delegates to `:sharedUi`'s single-source-of-truth [com.music.bitchord.ui.components.glass.resolveIosSwitchTrackColor]. */
internal fun resolveIosSwitchTrackColor(
    checked: Boolean,
    dark: Boolean,
    accentStyle: AccentStyle,
    accent: Color,
): Color = com.music.bitchord.ui.components.glass.resolveIosSwitchTrackColor(
    checked = checked,
    dark = dark,
    accentStyle = accentStyle,
    accent = accent,
)

/** Delegates to `:sharedUi`'s single-source-of-truth [com.music.bitchord.ui.components.glass.IosSwitch]. */
@Composable
fun IosSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    thumbContent: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: SwitchColors? = null,
) = com.music.bitchord.ui.components.glass.IosSwitch(
    checked = checked,
    onCheckedChange = onCheckedChange,
    modifier = modifier,
    thumbContent = thumbContent,
    enabled = enabled,
    colors = colors,
)
