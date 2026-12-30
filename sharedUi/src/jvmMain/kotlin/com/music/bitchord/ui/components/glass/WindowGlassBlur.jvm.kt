package com.music.bitchord.ui.components.glass

import androidx.compose.runtime.Composable
import androidx.compose.ui.window.DialogProperties

@Composable
actual fun rememberApplyWindowGlassBlur(
    enabled: Boolean,
    blurRadiusDp: Float,
    dimAmount: Float?,
): Boolean = false

actual fun normalizeGlassDialogProperties(properties: DialogProperties): DialogProperties =
    DialogProperties(
        dismissOnBackPress = properties.dismissOnBackPress,
        dismissOnClickOutside = properties.dismissOnClickOutside,
        usePlatformDefaultWidth = false,
    )
