@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.music.bitchord.playback.crossfade

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.data.AppDiagnostics
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.AutomixLiveStatus
import com.music.bitchord.data.settings.AutomixPerformanceMode
import com.music.bitchord.data.settings.AutomixStylePreset
import com.music.bitchord.data.settings.resolveFadeLiveStatus
import com.music.bitchord.data.settings.resolveLoopLiveStatus
import com.music.bitchord.data.settings.MixBlend
import com.music.bitchord.data.settings.MixDeck
import com.music.bitchord.data.settings.MixTransitionView
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.data.settings.SmartAnalysis
import com.music.bitchord.data.settings.TrackAnalysisState
import com.music.bitchord.data.settings.TransitionWindow
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.QueueEntryIdentity
import com.music.bitchord.playback.loopmix.LoopMixPort
import com.music.bitchord.playback.loopmix.LoopMixRenderer
import com.music.bitchord.playback.loopmix.LoopMixSession
import com.music.bitchord.playback.loopmix.LoopRegion
import com.music.bitchord.playback.output.BackgroundFocusGate
import com.music.bitchord.playback.smart.AutomixOptions
import com.music.bitchord.playback.smart.CrossfadeMode
import com.music.bitchord.playback.smart.LoopMix
import com.music.bitchord.playback.smart.FILTER_ECHO_AT
import com.music.bitchord.playback.smart.FilterTransitionVariant
import com.music.bitchord.playback.smart.MixWaveform
import com.music.bitchord.playback.smart.TrackAnalysis
import com.music.bitchord.playback.smart.TransitionPlan
import com.music.bitchord.playback.smart.TransitionStyle
import com.music.bitchord.playback.smart.TransitionTrackInfo
import com.music.bitchord.playback.smart.echoTailSeconds
import com.music.bitchord.playback.smart.harmonicCompatibilityScore
import com.music.bitchord.playback.smart.planTransition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import java.util.Locale


/** Close enough to the listener's own speed to call the ease done. */
internal const val EASE_DONE = 1e-4

/**
 * On PCM16 routes Media3 routes speed through `SonicAudioProcessor`, where every
 * live `setPlaybackSpeed()` drains Sonic and cold-recreates it; settle once with
 * a short clickless notch instead of stepping beat-by-beat.
 */
internal fun shouldUseSingleClicklessEase(stretch: Double, usesSonicSpeed: Boolean): Boolean =
    usesSonicSpeed && abs(stretch) >= EASE_DONE

/**
 * Shared trim for two tracks overlapping.
 *
 * Equal-power faders assume uncorrelated material. DJ bass-swap curves can
 * hold both faders at 1.0, and correlated bass then sums coherently, so
 * `1/sqrt(sum)` still permits ~1.19 full scale and hard clipping. Dividing by
 * the gain sum guarantees the pair cannot exceed full scale for any
 * correlation; it costs at most the extra trim at the overlap.
 */
internal fun crossfadeHeadroom(incomingGain: Float, outgoingGain: Float): Float {
    val sum = incomingGain.coerceAtLeast(0f) + outgoingGain.coerceAtLeast(0f)
    return if (sum <= 1f) 1f else 1f / sum
}

/**
 * A queue replacement or seek changes what the incoming item is, so the standby
 * copy is no longer a valid tail and the blend must be dropped. AutoPlay's
 * append does not change the playing item and is reconciled instead.
 */
internal fun shouldBailOnTransition(reason: Int): Boolean =
    reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED ||
        reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK

/** True when the transition would pair the current item with itself. */
internal fun isSelfTransition(currentIndex: Int, nextIndex: Int): Boolean = currentIndex == nextIndex

/** Whether any surface can show a mix waveform, making prefetch worthwhile. */
internal fun shouldPrefetchMixWaves(view: Any?, preview: Any?): Boolean = view != null || preview != null

/**
 * Closes a native renderer after a delay even when the service scope that
 * scheduled it is cancelled: otherwise nativeDestroy never runs on teardown.
 */
internal fun closeLoopRendererLater(scope: CoroutineScope, delayMs: Long, renderer: AutoCloseable) {
    CoroutineScope(scope.coroutineContext + NonCancellable).launch {
        delay(delayMs)
        renderer.close()
    }
}

internal const val ARM_LEAD_MS = 4_000L

/**
 * Wider arm-ahead lead for remote/streamed incoming tracks when AutoMix is
 * enabled, giving network resolution, cue-point range requests, and artwork
 * prefetch enough headroom to reach ready state before the mix-out point arrives.
 */
internal const val REMOTE_ARM_LEAD_MS = 10_000L

/**
 * Extra arm-ahead headroom when Direct Source Stream is active, where Hi-Res
 * addon streams (e.g., 24-bit/96 kHz FLAC) preload only a bounded prefix and
 * may need network range-seeks to reach [TransitionPlan.incomingCueTime].
 */
internal const val DIRECT_STREAM_ARM_LEAD_MS = 15_000L

internal const val ARM_TIMEOUT_MS = 12_000L

/** Extra buffer past [armLeadMs] before arming times out. */
internal const val ARM_TIMEOUT_MARGIN_MS = 6_000L

internal fun armLeadMsForScheme(
    scheme: String?,
    smart: Boolean,
    directStream: Boolean = false,
): Long {
    if (!smart || scheme.isNullOrBlank()) return ARM_LEAD_MS
    val isLocal = scheme.equals("file", ignoreCase = true) ||
        scheme.equals("content", ignoreCase = true)
    if (isLocal) return ARM_LEAD_MS
    return if (directStream) DIRECT_STREAM_ARM_LEAD_MS else REMOTE_ARM_LEAD_MS
}

internal fun armDeadlineOffsetMs(armLeadMs: Long, rampMs: Long): Long =
    maxOf(ARM_TIMEOUT_MS, armLeadMs + ARM_TIMEOUT_MARGIN_MS) + rampMs.coerceAtLeast(0L)

internal const val MAX_ARM_RETRIES = 3
internal const val ARM_RETRY_COOLDOWN_MS = 1_500L
internal const val LATE_BUFFER_GRACE_MS = 6_000L

/**
 * Minimum late-window fade length. At 2.0 s, the second half after midpoint
 * handoff is at least 1.0 s, clearing [AutoMixArtworkTuning.MIN_WINDOW_SECONDS]
 * (0.8 s) so the full artwork dissolve animation still plays on late fallbacks.
 */
internal const val MIN_LATE_FADE_MS = 2_000L

internal data class SmartArmWindow(
    val startMs: Long,
    val endMs: Long,
    val fadeMs: Long,
    val reanchored: Boolean = false,
)

internal fun canAttemptArm(attempts: Int, nowMs: Long, retryAfterMs: Long): Boolean =
    attempts < MAX_ARM_RETRIES && nowMs >= retryAfterMs

internal fun effectiveArmCueMs(plannedCueMs: Long, scheme: String?, attemptIndex: Int): Long {
    val safeCue = plannedCueMs.coerceAtLeast(0L)
    if (safeCue == 0L || attemptIndex <= 0) return safeCue
    val isLocal = scheme.isNullOrBlank() ||
        scheme.equals("file", ignoreCase = true) ||
        scheme.equals("content", ignoreCase = true)
    return if (isLocal) safeCue else 0L
}

internal fun shouldTimeoutArming(
    nowMs: Long,
    armDeadlineMs: Long,
    atFadePoint: Boolean,
    fadePointReachedAtMs: Long,
    isBuffering: Boolean,
    outRemainingMs: Long,
): Boolean {
    if (nowMs <= armDeadlineMs) return false
    if (!isBuffering) return true
    if (!atFadePoint) return false
    if (outRemainingMs <= MIN_LATE_FADE_MS) return true
    val graceStart = if (fadePointReachedAtMs > 0L) fadePointReachedAtMs else armDeadlineMs
    return nowMs > graceStart + LATE_BUFFER_GRACE_MS
}

internal fun resolveEffectiveSmartWindow(
    currentPosMs: Long,
    durationMs: Long,
    plannedStartMs: Long,
    plannedEndMs: Long,
    plannedFadeMs: Long,
): SmartArmWindow? {
    if (durationMs <= 0L || plannedFadeMs <= 0L) return null
    val clampedEnd = plannedEndMs.coerceIn(0L, durationMs)
    val keepThreshold = minOf(MIN_LATE_FADE_MS, plannedFadeMs)
    if (clampedEnd - currentPosMs >= keepThreshold) {
        return SmartArmWindow(
            startMs = plannedStartMs.coerceIn(0L, clampedEnd),
            endMs = clampedEnd,
            fadeMs = plannedFadeMs,
            reanchored = false,
        )
    }
    val remainingToDuration = durationMs - currentPosMs
    if (remainingToDuration < MIN_LATE_FADE_MS) return null
    val effectiveFade = minOf(plannedFadeMs, remainingToDuration)
    val effectiveStart = (durationMs - effectiveFade).coerceAtLeast(currentPosMs)
    return SmartArmWindow(
        startMs = effectiveStart,
        endMs = durationMs,
        fadeMs = effectiveFade,
        reanchored = true,
    )
}
