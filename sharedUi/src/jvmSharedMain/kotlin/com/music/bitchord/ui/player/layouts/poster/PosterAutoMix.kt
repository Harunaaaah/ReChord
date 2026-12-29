/*
 * Vinyl (black) and Poster skin concepts inspired by Mochy Music by @realidkroo
 * (https://github.com/realidkroo/Mochy-Music, GPL-3.0).
 * Licensed under the GNU General Public License v3.0 (see LICENSE and NOTICE).
 */
package com.music.bitchord.ui.player.layouts.poster

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.ui.player.controls.MixPulse
import com.music.bitchord.ui.player.controls.MixingLabel
import com.music.bitchord.ui.player.PlayerPlatform
import com.music.bitchord.ui.player.PlayerSettings
import com.music.bitchord.ui.player.layouts.common.LayoutPlayerArgs
import com.music.bitchord.ui.player.controls.rememberMixPulse

internal const val POSTER_WINDOW_FADE_MS = 380
private const val POSTER_WINDOW_FEATHER_SHARE = 0.28f
private const val POSTER_WINDOW_FEATHER_STEPS = 5

// Precomputed (stopPosition, smoothstepWeight) pairs so drawPosterTransitionWindow
// avoids per-frame list allocations while feathering both ends of the curved marker.
private val POSTER_FEATHER_WEIGHTS: Array<Pair<Float, Float>> = run {
    val ramp = Array(POSTER_WINDOW_FEATHER_STEPS + 1) { step ->
        val t = step / POSTER_WINDOW_FEATHER_STEPS.toFloat()
        t to (t * t * (3f - 2f * t))
    }
    Array(ramp.size * 2) { idx ->
        if (idx < ramp.size) {
            val (t, w) = ramp[idx]
            (POSTER_WINDOW_FEATHER_SHARE * t) to w
        } else {
            val (t, w) = ramp[ramp.size - 1 - (idx - ramp.size)]
            (1f - POSTER_WINDOW_FEATHER_SHARE * t) to w
        }
    }
}

internal fun posterSuppressesOriginalTransition(
    layout: NowPlayingLayout,
    smartFadeEnabled: Boolean,
    bitPerfectActive: Boolean = false,
): Boolean = layout == NowPlayingLayout.POSTER && smartFadeEnabled && !bitPerfectActive

internal fun posterTransitionWindowSegment(
    totalLength: Float,
    window: ClosedFloatingPointRange<Float>?,
): Pair<Float, Float>? {
    if (totalLength <= 0f || window == null) return null
    val startFraction = window.start.coerceIn(0f, 1f)
    val endFraction = window.endInclusive.coerceIn(0f, 1f)
    if (endFraction <= startFraction) return null
    val startDist = totalLength * startFraction
    val endDist = totalLength * endFraction
    return if (endDist > startDist) startDist to endDist else null
}

/** How a mix shows on the poster: no slide between songs, a marker on the rim, and a pulse along it. */
@Stable
internal data class PosterAutoMixState(
    val suppressOriginalTransition: Boolean = false,
    val transitionWindow: ClosedFloatingPointRange<Float>? = null,
    val mixPulse: MixPulse? = null,
)

@Composable
internal fun rememberPosterAutoMixState(args: LayoutPlayerArgs): PosterAutoMixState {
    if (args.preview) return PosterAutoMixState()
    val smartFadeEnabled by PlayerSettings.smartFadeEnabled.collectAsStateWithLifecycle()
    val outputFormat by PlayerPlatform.host.outputFormat.collectAsStateWithLifecycle()
    val rawWindow by PlayerSettings.smartTransitionWindow.collectAsStateWithLifecycle()
    val mixBlend = PlayerSettings.smartMixBlend.collectAsStateWithLifecycle()
    val mixPulse = rememberMixPulse({ mixBlend.value }, enabled = !args.reduceAnimation)
    val window = rawWindow?.takeIf { it.end > it.start }?.let { it.start..it.end }
    return PosterAutoMixState(
        suppressOriginalTransition = posterSuppressesOriginalTransition(
            layout = NowPlayingLayout.POSTER,
            smartFadeEnabled = smartFadeEnabled,
            bitPerfectActive = outputFormat.bitPerfect,
        ),
        transitionWindow = window,
        mixPulse = mixPulse,
    )
}

/** The quality label, or "Mixing" in its place while two songs are being mixed. */
@Composable
internal fun PosterQualityOrMixingSlot(
    mixPulse: MixPulse?,
    quality: @Composable () -> Unit,
) {
    if (mixPulse == null) {
        quality()
        return
    }
    val mixingShown by remember(mixPulse) { derivedStateOf { mixPulse.cover > 0f } }
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .then(if (mixingShown) Modifier.clearAndSetSemantics {} else Modifier)
                .graphicsLayer { alpha = 1f - mixPulse.cover },
        ) {
            quality()
        }
        if (mixingShown) {
            Box(
                Modifier
                    .matchParentSize()
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                    ) {},
            )
            MixingLabel(mixPulse)
        }
    }
}

internal fun DrawScope.drawPosterTransitionWindow(
    measure: PathMeasure,
    markerPath: Path,
    window: ClosedFloatingPointRange<Float>?,
    windowAlpha: Float,
    ink: Color,
    strokeWidth: Float,
) {
    if (windowAlpha <= 0.001f) return
    val (startDist, endDist) = posterTransitionWindowSegment(measure.length, window) ?: return
    markerPath.reset()
    if (!measure.getSegment(startDist, endDist, markerPath, true)) return

    val markerColor = lerp(ink, Color.White, 0.50f)
    val startPt = measure.getPosition(startDist)
    val endPt = measure.getPosition(endDist)
    val chord = (endPt - startPt).getDistance()
    val haloWidth = strokeWidth + 3.dp.toPx()

    if (chord > 0.5f) {
        fun featheredBrush(peakAlpha: Float): Brush {
            val stops = Array(POSTER_FEATHER_WEIGHTS.size) { i ->
                val (pos, weight) = POSTER_FEATHER_WEIGHTS[i]
                pos to markerColor.copy(alpha = peakAlpha * weight)
            }
            return Brush.linearGradient(
                colorStops = stops,
                start = startPt,
                end = endPt,
            )
        }
        drawPath(
            path = markerPath,
            brush = featheredBrush(0.24f * windowAlpha),
            style = Stroke(haloWidth, cap = StrokeCap.Round),
        )
        drawPath(
            path = markerPath,
            brush = featheredBrush(0.88f * windowAlpha),
            style = Stroke(strokeWidth, cap = StrokeCap.Round),
        )
    } else {
        drawPath(
            path = markerPath,
            color = markerColor.copy(alpha = 0.24f * windowAlpha),
            style = Stroke(haloWidth, cap = StrokeCap.Round),
        )
        drawPath(
            path = markerPath,
            color = markerColor.copy(alpha = 0.88f * windowAlpha),
            style = Stroke(strokeWidth, cap = StrokeCap.Round),
        )
    }
}
