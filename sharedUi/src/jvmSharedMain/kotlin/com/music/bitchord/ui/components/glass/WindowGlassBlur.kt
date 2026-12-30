package com.music.bitchord.ui.components.glass

import androidx.compose.runtime.Composable

/**
 * Applies native cross-window blur behind the enclosing modal dialog/sheet window when
 * supported by the platform and permitted by graphics settings.
 *
 * Returns `true` only when real hardware blur behind the window is actively engaged, so the
 * surface can step down its fill alpha slightly for an airy frosted look and step back up
 * for WCAG-AA contrast whenever window blur is unavailable or disabled.
 *
 * Pass [dimAmount] as `null` when the caller already paints its own Compose scrim (such as
 * Material 3's `ModalBottomSheet`) to avoid double-dimming.
 */
@Composable
expect fun rememberApplyWindowGlassBlur(
    enabled: Boolean = true,
    blurRadiusDp: Float = 14f,
    dimAmount: Float? = null,
): Boolean
