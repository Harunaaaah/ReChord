package com.music.bitchord.ui.player.layouts.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.music.bitchord.ui.effects.LocalGraphicsEffects
import com.music.bitchord.ui.effects.effectiveFrameRateCap
import com.music.bitchord.ui.effects.rememberFramePacer
import com.music.bitchord.ui.graphics.ColorUtils
import com.music.bitchord.ui.graphics.smootherStep
import com.music.bitchord.ui.player.PlayerPlatform
import com.music.bitchord.ui.player.automix.MeshPalette
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

internal const val AURORA_MAX_FPS = 30
internal const val AURORA_MAX_BASS_BLOOM = 0.12f
private const val AURORA_ORBIT_RAD_PER_SEC = 0.22f
private const val AURORA_PHASE_RESET_LIMIT = 1_000_000f

private val AURORA_FALLBACK_COLORS = listOf(
    Color(0xFF4C2A85),
    Color(0xFF9C2F7C),
    Color(0xFF1F3B6D),
    Color(0xFFB8405E),
)

private val AURORA_ANCHORS_X = floatArrayOf(0.18f, 0.84f, 0.78f, 0.22f)
private val AURORA_ANCHORS_Y = floatArrayOf(0.22f, 0.18f, 0.80f, 0.82f)
private val AURORA_SPEEDS = floatArrayOf(1.0f, -0.73f, 0.87f, -1.13f)
private val AURORA_BASE_RADII = floatArrayOf(0.78f, 0.72f, 0.80f, 0.74f)
private val AURORA_STOP_POSITIONS = floatArrayOf(0f, 0.24f, 0.50f, 0.76f, 1f)
private val AURORA_STOP_WEIGHTS = FloatArray(AURORA_STOP_POSITIONS.size) { i ->
    1f - smootherStep(AURORA_STOP_POSITIONS[i])
}

internal data class AuroraBlobSpec(
    val centerXFraction: Float,
    val centerYFraction: Float,
    val radiusFraction: Float,
    val alpha: Float,
)

/** Clamps the aurora frame rate to at most [AURORA_MAX_FPS], honoring any lower user cap. */
internal fun auroraEffectiveFps(chosenMaxFps: Int): Int =
    effectiveFrameRateCap(chosenMaxFps, AURORA_MAX_FPS)

/**
 * Smooths raw audio bass energy (`0..1`, or `< 0f` when unheard) into a subtle radius/alpha bloom
 * strictly bounded to `0f..AURORA_MAX_BASS_BLOOM`.
 */
internal fun auroraBassBloom(
    rawBass: Float,
    currentBloom: Float,
    dtSeconds: Float,
    bassReactive: Boolean,
): Float {
    val safeCurrent = if (currentBloom.isFinite()) currentBloom.coerceIn(0f, AURORA_MAX_BASS_BLOOM) else 0f
    val dt = if (dtSeconds.isFinite()) dtSeconds.coerceIn(0.001f, 0.1f) else 0.033f
    val target = if (bassReactive && rawBass.isFinite() && rawBass >= 0f) {
        rawBass.coerceIn(0f, 1f) * AURORA_MAX_BASS_BLOOM
    } else {
        0f
    }
    val rate = if (target > safeCurrent) 14f else 5f
    val factor = 1f - exp(-dt * rate)
    val next = safeCurrent + (target - safeCurrent) * factor
    return if (!bassReactive && next < 0.001f) 0f else next.coerceIn(0f, AURORA_MAX_BASS_BLOOM)
}

/** Deterministic orbital position, radius, and alpha for aurora blob [index] (`0..3`). */
internal fun computeAuroraBlob(
    index: Int,
    phaseRadians: Float,
    bassBloom: Float,
): AuroraBlobSpec {
    val slot = ((index % 4) + 4) % 4
    val phase = if (phaseRadians.isFinite()) phaseRadians else 0f
    val bloom = if (bassBloom.isFinite()) bassBloom.coerceIn(0f, AURORA_MAX_BASS_BLOOM) else 0f
    val speed = AURORA_SPEEDS[slot]
    val cx = AURORA_ANCHORS_X[slot] + 0.16f * cos(phase * speed + slot * 1.65f)
    val cy = AURORA_ANCHORS_Y[slot] + 0.15f * sin(phase * speed * 0.91f + slot * 2.15f)
    val radius = AURORA_BASE_RADII[slot] * (1f + bloom)
    val alpha = (0.56f + bloom * 1.15f).coerceIn(0f, 0.74f)
    return AuroraBlobSpec(cx, cy, radius, alpha)
}

/**
 * Ensures 4 dark-friendly aurora slots so white foreground chrome stays crisp.
 * Neutral/achromatic artwork (low RGB chroma) stays strictly neutral instead of shifting toward red.
 */
internal fun tuneAuroraPalette(colors: List<Color>): List<Color> {
    val source = if (colors.isEmpty()) AURORA_FALLBACK_COLORS else colors
    return List(4) { i ->
        val raw = source[i % source.size]
        val chroma = maxOf(raw.red, raw.green, raw.blue) - minOf(raw.red, raw.green, raw.blue)
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(raw.toArgb(), hsl)
        if (chroma < 0.08f) {
            hsl[1] = 0f
            hsl[2] = hsl[2].coerceIn(0.20f, 0.46f)
        } else {
            hsl[1] = (hsl[1] * 1.35f).coerceIn(0.24f, 0.94f)
            hsl[2] = hsl[2].coerceIn(0.28f, 0.58f)
        }
        Color(ColorUtils.HSLToColor(hsl))
    }
}

/**
 * Zero-blur 4-blob orbiting radial-gradient backdrop for Now Playing.
 *
 * Uses direct soft radial gradients with `smootherStep` falloff on a single [Canvas] instead of
 * re-running a full-screen `RenderEffect.blur` pass every frame, paced at `<= 30fps` and frozen
 * when paused or when `reduceAnimation` is enabled.
 */
@Composable
internal fun AuroraMeshBackdrop(
    palette: MeshPalette,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    paused: Boolean = false,
    reduceAnimation: Boolean = false,
    snapColors: Boolean = false,
    colorFadeMillis: Int = 900,
    previousPalette: MeshPalette? = null,
    nextPalette: MeshPalette? = null,
    swipeOffset: () -> Float = { 0f },
    alpha: () -> Float = { 1f },
) {
    val effects = LocalGraphicsEffects.current
    val tuned = remember(palette) { tuneAuroraPalette(palette.colors) }
    val baseTarget = remember(tuned) { lerp(BACKDROP_BASE, tuned.first(), 0.32f) }
    val prevTuned = remember(previousPalette) { previousPalette?.let { tuneAuroraPalette(it.colors) } }
    val prevBase = remember(prevTuned) { prevTuned?.let { lerp(BACKDROP_BASE, it.first(), 0.32f) } }
    val nextTuned = remember(nextPalette) { nextPalette?.let { tuneAuroraPalette(it.colors) } }
    val nextBase = remember(nextTuned) { nextTuned?.let { lerp(BACKDROP_BASE, it.first(), 0.32f) } }

    val colorSpec: AnimationSpec<Color> = if (reduceAnimation || snapColors || colorFadeMillis <= 0) {
        snap()
    } else {
        tween(colorFadeMillis)
    }
    val baseColor by animateColorAsState(baseTarget, colorSpec, label = "auroraBase")
    val blob0 by animateColorAsState(tuned[0], colorSpec, label = "auroraBlob0")
    val blob1 by animateColorAsState(tuned[1], colorSpec, label = "auroraBlob1")
    val blob2 by animateColorAsState(tuned[2], colorSpec, label = "auroraBlob2")
    val blob3 by animateColorAsState(tuned[3], colorSpec, label = "auroraBlob3")

    val activeMotion = isPlaying && !paused && !reduceAnimation
    val bassReactive = activeMotion && effects.colorBlending && effects.audioVisualizer

    if (bassReactive) {
        DisposableEffect(Unit) {
            PlayerPlatform.host.setVisualizerActive(true)
            onDispose { PlayerPlatform.host.setVisualizerActive(false) }
        }
    }

    val phaseState = remember { mutableFloatStateOf(0f) }
    val bassBloomState = remember { mutableFloatStateOf(0f) }
    val pacer = rememberFramePacer(AURORA_MAX_FPS)

    LaunchedEffect(activeMotion, bassReactive, reduceAnimation, pacer) {
        if (reduceAnimation) {
            bassBloomState.floatValue = 0f
            return@LaunchedEffect
        }
        if (!activeMotion && bassBloomState.floatValue == 0f) {
            return@LaunchedEffect
        }
        var lastNs = 0L
        while (true) {
            val now = pacer.awaitFrame()
            val dt = if (lastNs == 0L) 0.033f else ((now - lastNs) / 1e9f).coerceIn(0.001f, 0.1f)
            lastNs = now
            if (activeMotion) {
                val nextPhase = phaseState.floatValue + dt * AURORA_ORBIT_RAD_PER_SEC
                phaseState.floatValue = if (abs(nextPhase) > AURORA_PHASE_RESET_LIMIT) 0f else nextPhase
            }
            val rawBass = if (bassReactive) PlayerPlatform.host.readVisualizerBass() else -1f
            val bloom = auroraBassBloom(rawBass, bassBloomState.floatValue, dt, bassReactive)
            bassBloomState.floatValue = bloom
            if (!activeMotion && bloom == 0f) break
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .graphicsLayer { this.alpha = alpha() },
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val offset = swipeOffset().coerceIn(-1f, 1f)
        val neighborTuned = when {
            offset > 0.001f -> prevTuned
            offset < -0.001f -> nextTuned
            else -> null
        }
        val neighborBase = when {
            offset > 0.001f -> prevBase
            offset < -0.001f -> nextBase
            else -> null
        }
        val blend = if (neighborTuned != null) abs(offset) else 0f

        val currentBase = if (snapColors) baseTarget else baseColor
        drawRect(if (neighborBase != null && blend > 0f) lerp(currentBase, neighborBase, blend) else currentBase)

        val phase = phaseState.floatValue
        val bloom = bassBloomState.floatValue
        val maxDim = size.maxDimension
        val colors = if (snapColors) {
            arrayOf(tuned[0], tuned[1], tuned[2], tuned[3])
        } else {
            arrayOf(blob0, blob1, blob2, blob3)
        }

        for (i in 0 until 4) {
            val spec = computeAuroraBlob(i, phase, bloom)
            val center = Offset(spec.centerXFraction * w, spec.centerYFraction * h)
            val radius = (spec.radiusFraction * maxDim).coerceAtLeast(1f)
            val baseSlot = colors[i]
            val blobColor = if (neighborTuned != null && blend > 0f) {
                lerp(baseSlot, neighborTuned[i], blend)
            } else {
                baseSlot
            }
            val stops = Array(AURORA_STOP_POSITIONS.size) { s ->
                AURORA_STOP_POSITIONS[s] to blobColor.copy(alpha = spec.alpha * AURORA_STOP_WEIGHTS[s])
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = stops,
                    center = center,
                    radius = radius,
                ),
                radius = radius,
                center = center,
            )
        }

        // Soft vertical contrast scrim so white titles, lyrics, and transport chrome remain legible.
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.18f),
                0.45f to Color.Black.copy(alpha = 0.06f),
                1f to Color.Black.copy(alpha = 0.36f),
            ),
        )
    }
}
