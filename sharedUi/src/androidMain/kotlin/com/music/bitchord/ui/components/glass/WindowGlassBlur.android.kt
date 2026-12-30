package com.music.bitchord.ui.components.glass

import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.music.bitchord.ui.effects.LocalGraphicsEffects
import java.util.function.Consumer
import kotlin.math.roundToInt

@Composable
actual fun rememberApplyWindowGlassBlur(
    enabled: Boolean,
    blurRadiusDp: Float,
    dimAmount: Float?,
): Boolean {
    val effects = LocalGraphicsEffects.current
    val glassBlurAllowed = LocalGlassBlurAllowed.current
    val shouldBlur = enabled &&
        effects.blur &&
        glassBlurAllowed &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val view = LocalView.current
    val density = LocalDensity.current
    val window = remember(view) { findDialogWindow(view) }
    val safeRadiusDp = if (blurRadiusDp.isFinite()) blurRadiusDp.coerceIn(0f, 40f) else 0f
    val blurRadiusPx = remember(density, safeRadiusDp) {
        with(density) { safeRadiusDp.dp.toPx().roundToInt().coerceAtLeast(0) }
    }
    val safeDim = dimAmount?.takeIf { it.isFinite() }?.coerceIn(0f, 0.85f)

    var crossWindowBlurEnabled by remember(window, shouldBlur) {
        mutableStateOf(
            shouldBlur &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching {
                    view.context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
                }.getOrDefault(false),
        )
    }

    DisposableEffect(window, shouldBlur, blurRadiusPx, safeDim) {
        if (!shouldBlur || window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || blurRadiusPx <= 0) {
            crossWindowBlurEnabled = false
            return@DisposableEffect onDispose {}
        }
        val windowManager = view.context.getSystemService(WindowManager::class.java)
        if (windowManager == null) {
            crossWindowBlurEnabled = false
            return@DisposableEffect onDispose {}
        }

        val hadBlurFlag = (window.attributes.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0
        val origBlurRadius = window.attributes.blurBehindRadius
        val hadDimFlag = (window.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0
        val origDimAmount = window.attributes.dimAmount

        fun applyBlurState(active: Boolean) {
            runCatching {
                val attrs = window.attributes
                if (active) {
                    attrs.flags = attrs.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                    attrs.blurBehindRadius = blurRadiusPx
                    if (safeDim != null) {
                        attrs.flags = attrs.flags or WindowManager.LayoutParams.FLAG_DIM_BEHIND
                        attrs.dimAmount = safeDim
                    }
                } else {
                    attrs.flags = attrs.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
                    attrs.blurBehindRadius = 0
                }
                window.attributes = attrs
            }
        }

        val initialActive = runCatching { windowManager.isCrossWindowBlurEnabled }.getOrDefault(false)
        crossWindowBlurEnabled = initialActive
        applyBlurState(initialActive)

        val listener = Consumer<Boolean> { isEnabled ->
            crossWindowBlurEnabled = isEnabled
            applyBlurState(isEnabled)
        }
        runCatching {
            windowManager.addCrossWindowBlurEnabledListener(view.context.mainExecutor, listener)
        }

        onDispose {
            runCatching { windowManager.removeCrossWindowBlurEnabledListener(listener) }
            runCatching {
                val attrs = window.attributes
                attrs.flags = if (hadBlurFlag) {
                    attrs.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                } else {
                    attrs.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
                }
                attrs.blurBehindRadius = origBlurRadius
                if (safeDim != null) {
                    attrs.flags = if (hadDimFlag) {
                        attrs.flags or WindowManager.LayoutParams.FLAG_DIM_BEHIND
                    } else {
                        attrs.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
                    }
                    attrs.dimAmount = origDimAmount
                }
                window.attributes = attrs
            }
        }
    }

    return shouldBlur && window != null && blurRadiusPx > 0 && crossWindowBlurEnabled
}

actual fun normalizeGlassDialogProperties(properties: DialogProperties): DialogProperties =
    DialogProperties(
        dismissOnBackPress = properties.dismissOnBackPress,
        dismissOnClickOutside = properties.dismissOnClickOutside,
        securePolicy = properties.securePolicy,
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false,
    )

private fun findDialogWindow(view: View): Window? {
    var parent: Any? = view.parent
    while (parent != null) {
        if (parent is DialogWindowProvider) return parent.window
        parent = (parent as? View)?.parent
    }
    return null
}
