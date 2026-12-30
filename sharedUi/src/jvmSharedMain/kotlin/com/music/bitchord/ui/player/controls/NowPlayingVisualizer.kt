package com.music.bitchord.ui.player.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.ui.effects.LocalGraphicsEffects
import com.music.bitchord.ui.effects.rememberFramePacer
import com.music.bitchord.ui.player.PlayerPlatform
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

internal const val NOW_PLAYING_VISUALIZER_BANDS = 24
internal const val VISUALIZER_MIN_HEIGHT_DP = 460f
private const val VISUALIZER_MAX_FPS = 45
private const val VISUALIZER_ATTACK_RATE = 26f
private const val VISUALIZER_RELEASE_RATE = 10f
private const val VISUALIZER_SETTLE_FLOOR = 0.004f

/**
 * Pure visibility policy for the Standard Now Playing live visualizer ribbon.
 * Auto-hides when disabled in Graphics Quality, when reduced motion is active, when Lyrics or
 * Queue occupies the screen, or on compact screens (`< 460dp`, such as DAPs / Car / phone landscape).
 */
internal fun isNowPlayingVisualizerAllowed(
    audioVisualizerEnabled: Boolean,
    reduceAnimation: Boolean,
    lyricsOpen: Boolean,
    queueOpen: Boolean,
    containerHeightDp: Float,
): Boolean =
    audioVisualizerEnabled &&
        !reduceAnimation &&
        !lyricsOpen &&
        !queueOpen &&
        containerHeightDp.isFinite() &&
        containerHeightDp >= VISUALIZER_MIN_HEIGHT_DP

/**
 * Maps 24 raw FFT bands into a symmetric, center-weighted 24-capsule mirrored array.
 * Bass/low-mid energy drives the center bars while higher harmonics fan out symmetrically to the
 * edges with a smooth arch taper.
 */
internal fun mapSpectrumToMirroredBars(
    rawBands: FloatArray,
    outBars: FloatArray,
) {
    val count = outBars.size
    if (count == 0) return
    val half = count / 2
    val rawSize = rawBands.size
    for (d in 0 until half) {
        val rawEnergy = if (rawSize > 0) {
            val idxA = (d * 2).coerceAtMost(rawSize - 1)
            val idxB = (d * 2 + 1).coerceAtMost(rawSize - 1)
            val a = rawBands[idxA].let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
            val b = rawBands[idxB].let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
            (a + b) * 0.5f
        } else {
            0f
        }
        val leftIdx = half - 1 - d
        val rightIdx = count - 1 - leftIdx
        val arch = 0.45f + 0.55f * sin(PI * (leftIdx + 0.5) / count).toFloat()
        val level = (rawEnergy * arch).coerceIn(0f, 1f)
        outBars[leftIdx] = level
        outBars[rightIdx] = level
    }
    if (count % 2 == 1) {
        val mid = half
        val energy = if (rawSize > 0 && rawBands[0].isFinite()) rawBands[0].coerceIn(0f, 1f) else 0f
        outBars[mid] = energy
    }
}

/**
 * Advances [current] bar heights toward [target] with fast attack and smooth release.
 * Returns the peak level across all bars (`0f` once fully settled after pause).
 */
internal fun stepVisualizerEnvelope(
    current: FloatArray,
    target: FloatArray,
    dtSeconds: Float,
    listening: Boolean,
): Float {
    val dt = if (dtSeconds.isFinite()) dtSeconds.coerceIn(0.001f, 0.08f) else 0.016f
    val attack = 1f - exp(-dt * VISUALIZER_ATTACK_RATE)
    val release = 1f - exp(-dt * VISUALIZER_RELEASE_RATE)
    var peak = 0f
    for (i in current.indices) {
        val prev = if (current[i].isFinite()) current[i].coerceIn(0f, 1f) else 0f
        val rawTarget = if (listening && i < target.size && target[i].isFinite()) {
            target[i].coerceIn(0f, 1f)
        } else {
            0f
        }
        val next = prev + (rawTarget - prev) * if (rawTarget > prev) attack else release
        val clamped = if (next < VISUALIZER_SETTLE_FLOOR) 0f else next.coerceIn(0f, 1f)
        current[i] = clamped
        if (clamped > peak) peak = clamped
    }
    return peak
}

internal class NowPlayingVisualizerState {
    val bars = FloatArray(NOW_PLAYING_VISUALIZER_BANDS)
    private val raw = FloatArray(NOW_PLAYING_VISUALIZER_BANDS)
    private val mirrored = FloatArray(NOW_PLAYING_VISUALIZER_BANDS)
    var peak = 0f
        private set

    var tick by mutableLongStateOf(0L)
        private set

    fun clear() {
        bars.fill(0f)
        peak = 0f
        tick++
    }

    fun step(nowNs: Long, dtSeconds: Float, listening: Boolean): Float {
        val hasAudio = listening && PlayerPlatform.host.readVisualizerSpectrum(raw)
        if (hasAudio) {
            mapSpectrumToMirroredBars(raw, mirrored)
        }
        peak = stepVisualizerEnvelope(bars, mirrored, dtSeconds, listening = hasAudio)
        tick = nowNs
        return peak
    }
}

/**
 * Mirrored 24-band live capsule spectrum ribbon mounted above the Standard Now Playing seek bar.
 *
 * Reads the shared read-only PCM spectrum tap (Media3 + Bit-Perfect USB DAC safe), draws in a
 * single [Canvas] pass with zero per-frame recomposition, and stops ticking cleanly when paused.
 */
@Composable
internal fun NowPlayingVisualizer(
    isPlaying: Boolean,
    reduceAnimation: Boolean,
    visible: Boolean,
    modifier: Modifier = Modifier,
    height: Dp = 24.dp,
    tint: Color = Color.Unspecified,
) {
    val effects = LocalGraphicsEffects.current
    if (!effects.audioVisualizer || reduceAnimation || !visible) return

    val state = remember { NowPlayingVisualizerState() }

    if (isPlaying) {
        DisposableEffect(Unit) {
            PlayerPlatform.host.setVisualizerActive(true)
            onDispose { PlayerPlatform.host.setVisualizerActive(false) }
        }
    }

    val pacer = rememberFramePacer(VISUALIZER_MAX_FPS)
    LaunchedEffect(isPlaying, pacer) {
        if (!isPlaying && state.peak == 0f) {
            return@LaunchedEffect
        }
        var lastNs = 0L
        while (true) {
            val now = pacer.awaitFrame()
            val dt = if (lastNs == 0L) 0.016f else ((now - lastNs) / 1e9f).coerceIn(0.001f, 0.08f)
            lastNs = now
            val peak = state.step(now, dt, listening = isPlaying)
            if (!isPlaying && peak == 0f) break
        }
    }

    val baseAccent = if (tint != Color.Unspecified) tint else LocalPlayerAccent.current
    val ribbonTint = remember(baseAccent) { lerp(baseAccent, Color.White, 0.35f) }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        // Subscribe draw pass only — never triggers composable recomposition.
        @Suppress("UNUSED_VARIABLE")
        val frameTick = state.tick
        val peak = state.peak
        if (!isPlaying && peak <= 0f) return@Canvas

        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val count = state.bars.size
        val slotW = w / count
        val barW = (slotW * 0.46f).coerceIn(2.dp.toPx(), 4.dp.toPx())
        val radius = CornerRadius(barW * 0.5f, barW * 0.5f)
        val minBarH = barW
        val maxBarH = (h - 2.dp.toPx()).coerceAtLeast(minBarH)
        val centerY = h * 0.5f
        val restingScale = if (isPlaying) 1f else (peak * 12f).coerceIn(0f, 1f)

        for (i in 0 until count) {
            val level = state.bars[i]
            val edgeFade = (minOf(i + 1, count - i).coerceAtMost(4) / 4f)
            val barH = minBarH + (maxBarH - minBarH) * level
            val alpha = ((0.24f + level * 0.64f) * edgeFade * restingScale).coerceIn(0f, 0.90f)
            if (alpha <= 0.01f) continue
            val left = i * slotW + (slotW - barW) * 0.5f
            val top = centerY - barH * 0.5f
            drawRoundRect(
                color = ribbonTint.copy(alpha = alpha),
                topLeft = Offset(left, top),
                size = Size(barW, barH),
                cornerRadius = radius,
            )
        }
    }
}
