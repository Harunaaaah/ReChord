package com.music.bitchord.ui.player

import kotlin.math.abs

/**
 * Decision emitted by [MusicVideoSyncController.evaluate] on each sync tick.
 *
 * - [playWhenReady]: `null` means leave playWhenReady unchanged (e.g. when ended).
 * - [seekToMs]: non-null when the picture should seek to this video position.
 * - [targetSpeed]: non-null when playback speed should be adjusted toward this value.
 */
internal data class MusicVideoSyncAction(
    val playWhenReady: Boolean?,
    val seekToMs: Long? = null,
    val targetSpeed: Float? = null,
)

/**
 * Monotonic, jitter-resistant video-to-audio sync state machine.
 *
 * Bluetooth A2DP (e.g. LDAC 96 kHz with large AudioTrack buffers) can report
 * transient backward snaps or sawtooth stalls on `controller.currentPosition`
 * without any real discontinuity. This controller filters raw audio position
 * readings through a monotonic anchor, requires multi-tick confirmation before
 * issuing unannounced hard seeks, and applies deadbanded EMA rate nudges so
 * hardware video decoders do not flush repeatedly under Bluetooth clock jitter.
 */
internal class MusicVideoSyncController {

    private var anchored: Boolean = false
    private var anchorAtMs: Long = 0L
    private var anchorPosMs: Long = 0L

    private var pendingDiscontinuity: Boolean = false
    private var pendingMapResync: Boolean = false
    private var awaitingLandingCorrection: Boolean = false
    private var pendingJumpCount: Int = 0
    private var pendingJumpAnchorPosMs: Long = 0L
    private var pendingJumpAnchorAtMs: Long = 0L

    private var lastSeekAtMs: Long = Long.MIN_VALUE
    private var seekStartedAtMs: Long = 0L
    private var seekLeadMs: Long = INITIAL_SEEK_LEAD_MS

    private var smoothedDriftMs: Float = 0f
    private var hardDriftStreak: Int = 0
    private var hardDriftSign: Int = 0

    /** Current estimated seek lead in milliseconds (capped to avoid overshooting). */
    val currentSeekLeadMs: Long
        get() = seekLeadMs

    /** Reset state when a video is unloaded or a new stream is prepared. */
    fun reset(nowMs: Long? = null, initialAudioPosMs: Long? = null) {
        if (nowMs != null && initialAudioPosMs != null) {
            anchored = true
            anchorAtMs = nowMs
            anchorPosMs = initialAudioPosMs.coerceAtLeast(0L)
            lastSeekAtMs = nowMs
            awaitingLandingCorrection = true
        } else {
            anchored = false
            anchorAtMs = 0L
            anchorPosMs = 0L
            lastSeekAtMs = Long.MIN_VALUE
            awaitingLandingCorrection = false
        }
        pendingDiscontinuity = false
        pendingMapResync = false
        pendingJumpCount = 0
        pendingJumpAnchorPosMs = 0L
        pendingJumpAnchorAtMs = 0L
        seekStartedAtMs = 0L
        smoothedDriftMs = 0f
        hardDriftStreak = 0
        hardDriftSign = 0
    }

    /**
     * Notify that the audio player announced a real discontinuity (user seek,
     * track repeat, or track transition). Clears cooldowns and snaps the audio
     * anchor on the next [evaluate] call.
     */
    fun onDiscontinuity() {
        pendingDiscontinuity = true
        pendingMapResync = false
        lastSeekAtMs = Long.MIN_VALUE
        pendingJumpCount = 0
        smoothedDriftMs = 0f
        hardDriftStreak = 0
        hardDriftSign = 0
    }

    /**
     * Notify that the companion audio-to-video time mapping changed without any
     * audio discontinuity. Allows an immediate video seek while preserving the
     * monotonic audio clock anchor against Bluetooth jitter.
     */
    fun onVideoMapChanged() {
        pendingMapResync = true
        lastSeekAtMs = Long.MIN_VALUE
        smoothedDriftMs = 0f
        hardDriftStreak = 0
        hardDriftSign = 0
    }

    /** Record seek landing latency when the video decoder reaches STATE_READY. */
    fun onVideoReady(nowMs: Long) {
        if (seekStartedAtMs > 0L) {
            val took = (nowMs - seekStartedAtMs).coerceAtLeast(0L)
            seekLeadMs = ((seekLeadMs + took) / 2L).coerceIn(0L, MAX_SEEK_LEAD_MS)
            seekStartedAtMs = 0L
        }
    }

    /**
     * Produce a jitter-filtered, monotonic audio position from [rawAudioPosMs].
     * Announced discontinuities and paused states snap immediately.
     */
    internal fun sampleAudioPositionMs(
        rawAudioPosMs: Long,
        audioIsPlaying: Boolean,
        audioSpeed: Float,
        nowMs: Long,
    ): Long {
        val clampedRaw = rawAudioPosMs.coerceAtLeast(0L)
        if (!audioIsPlaying || pendingDiscontinuity || !anchored) {
            anchored = true
            anchorAtMs = nowMs
            anchorPosMs = clampedRaw
            pendingJumpCount = 0
            return anchorPosMs
        }

        val elapsedMs = (nowMs - anchorAtMs).coerceAtLeast(0L)
        val predictedMs = anchorPosMs + (elapsedMs * audioSpeed).toLong()
        val deltaMs = clampedRaw - predictedMs

        if (abs(deltaMs) <= AUDIO_CLOCK_WINDOW_MS) {
            pendingJumpCount = 0
            val blended = (predictedMs + deltaMs * AUDIO_CLOCK_BLEND_ALPHA).toLong()
            anchorPosMs = maxOf(anchorPosMs, blended)
            anchorAtMs = nowMs
            return anchorPosMs
        }

        val expectedPending = if (pendingJumpCount > 0) {
            val pendingElapsed = (nowMs - pendingJumpAnchorAtMs).coerceAtLeast(0L)
            pendingJumpAnchorPosMs + (pendingElapsed * audioSpeed).toLong()
        } else {
            Long.MIN_VALUE
        }
        if (pendingJumpCount > 0 && abs(clampedRaw - expectedPending) <= AUDIO_CLOCK_WINDOW_MS) {
            pendingJumpCount++
        } else {
            pendingJumpCount = 1
        }
        pendingJumpAnchorPosMs = clampedRaw
        pendingJumpAnchorAtMs = nowMs

        if (pendingJumpCount >= UNANNOUNCED_JUMP_CONFIRM_TICKS) {
            anchorPosMs = clampedRaw
            anchorAtMs = nowMs
            pendingJumpCount = 0
            return anchorPosMs
        }

        // Reject transient outlier/backward snap; hold smooth monotonic progression.
        anchorPosMs = maxOf(anchorPosMs, predictedMs)
        anchorAtMs = nowMs
        return anchorPosMs
    }

    /** Compute the sync action for the current tick. */
    fun evaluate(
        rawAudioPosMs: Long,
        audioIsPlaying: Boolean,
        audioSpeed: Float,
        videoPosMs: Long,
        videoDurationMs: Long,
        videoIsBuffering: Boolean,
        videoIsEnded: Boolean,
        nowMs: Long,
        mapToVideoPosition: (Long) -> Long = { it.coerceAtLeast(0L) },
    ): MusicVideoSyncAction {
        val wasDiscontinuity = pendingDiscontinuity
        val wasImmediateResync = wasDiscontinuity || pendingMapResync
        val filteredAudioPosMs = sampleAudioPositionMs(rawAudioPosMs, audioIsPlaying, audioSpeed, nowMs)
        val targetVideoPosMs = mapToVideoPosition(filteredAudioPosMs).coerceAtLeast(0L)
        pendingDiscontinuity = false
        pendingMapResync = false

        if (videoIsEnded) {
            awaitingLandingCorrection = false
            hardDriftStreak = 0
            hardDriftSign = 0
            smoothedDriftMs = 0f
            val canRewind = videoDurationMs > 0L &&
                targetVideoPosMs < videoDurationMs - ENDED_REWIND_MARGIN_MS &&
                (wasImmediateResync || cooldownElapsed(nowMs, PAUSED_SEEK_COOLDOWN_MS))
            if (canRewind) {
                recordSeek(nowMs, armLandingCorrection = false)
                return MusicVideoSyncAction(playWhenReady = null, seekToMs = targetVideoPosMs)
            }
            return MusicVideoSyncAction(playWhenReady = null)
        }

        if (!audioIsPlaying) {
            hardDriftStreak = 0
            hardDriftSign = 0
            smoothedDriftMs = 0f
            val shouldSeek = abs(videoPosMs - targetVideoPosMs) > PAUSED_SEEK_DRIFT_MS &&
                (wasImmediateResync || cooldownElapsed(nowMs, PAUSED_SEEK_COOLDOWN_MS))
            if (shouldSeek) {
                // Keep landing correction armed so if audio was briefly buffering
                // during a seek, the first ready playing tick still snaps tight.
                recordSeek(nowMs, armLandingCorrection = true)
            }
            return MusicVideoSyncAction(
                playWhenReady = false,
                seekToMs = if (shouldSeek) targetVideoPosMs else null,
                targetSpeed = audioSpeed,
            )
        }

        if (wasImmediateResync) {
            hardDriftStreak = 0
            hardDriftSign = 0
            smoothedDriftMs = 0f
            if (abs(videoPosMs - targetVideoPosMs) > DISCONTINUITY_SEEK_DRIFT_MS) {
                recordSeek(nowMs, armLandingCorrection = true)
                val leadAudioPos = filteredAudioPosMs + (seekLeadMs * audioSpeed).toLong()
                return MusicVideoSyncAction(
                    playWhenReady = true,
                    seekToMs = mapToVideoPosition(leadAudioPos).coerceAtLeast(0L),
                    targetSpeed = audioSpeed,
                )
            }
            awaitingLandingCorrection = false
            return MusicVideoSyncAction(playWhenReady = true, targetSpeed = audioSpeed)
        }

        if (videoIsBuffering) {
            hardDriftStreak = 0
            hardDriftSign = 0
            return MusicVideoSyncAction(playWhenReady = true)
        }

        val drift = videoPosMs - targetVideoPosMs
        if (awaitingLandingCorrection) {
            // One-shot tighter check on the first ready frame after a load or
            // seek so a slow decoder landing (e.g. 500-680 ms behind on speaker
            // or USB) snaps tight immediately without ever looping on Bluetooth.
            awaitingLandingCorrection = false
            if (abs(drift) > LANDING_SEEK_DRIFT_MS) {
                hardDriftStreak = 0
                hardDriftSign = 0
                smoothedDriftMs = 0f
                recordSeek(nowMs, armLandingCorrection = false)
                val leadAudioPos = filteredAudioPosMs + (seekLeadMs * audioSpeed).toLong()
                return MusicVideoSyncAction(
                    playWhenReady = true,
                    seekToMs = mapToVideoPosition(leadAudioPos).coerceAtLeast(0L),
                    targetSpeed = audioSpeed,
                )
            }
        }

        if (abs(drift) > HARD_SEEK_DRIFT_MS) {
            val sign = if (drift > 0L) 1 else -1
            hardDriftStreak = if (sign == hardDriftSign) hardDriftStreak + 1 else 1
            hardDriftSign = sign
            if (hardDriftStreak >= HARD_SEEK_CONFIRM_TICKS && cooldownElapsed(nowMs, SEEK_COOLDOWN_MS)) {
                hardDriftStreak = 0
                hardDriftSign = 0
                smoothedDriftMs = 0f
                recordSeek(nowMs, armLandingCorrection = false)
                val leadAudioPos = filteredAudioPosMs + (seekLeadMs * audioSpeed).toLong()
                return MusicVideoSyncAction(
                    playWhenReady = true,
                    seekToMs = mapToVideoPosition(leadAudioPos).coerceAtLeast(0L),
                    targetSpeed = audioSpeed,
                )
            }
        } else {
            hardDriftStreak = 0
            hardDriftSign = 0
        }

        smoothedDriftMs = DRIFT_EMA_KEEP * smoothedDriftMs + DRIFT_EMA_NEW * drift
        val nudge = if (abs(smoothedDriftMs) > IGNORE_DRIFT_MS) {
            (-smoothedDriftMs / NUDGE_DIVISOR).coerceIn(-MAX_NUDGE, MAX_NUDGE)
        } else {
            0f
        }
        return MusicVideoSyncAction(
            playWhenReady = true,
            targetSpeed = audioSpeed * (1f + nudge),
        )
    }

    private fun recordSeek(nowMs: Long, armLandingCorrection: Boolean) {
        lastSeekAtMs = nowMs
        seekStartedAtMs = nowMs
        awaitingLandingCorrection = armLandingCorrection
    }

    private fun cooldownElapsed(nowMs: Long, cooldownMs: Long): Boolean =
        lastSeekAtMs == Long.MIN_VALUE || nowMs - lastSeekAtMs > cooldownMs

    companion object {
        internal const val AUDIO_CLOCK_WINDOW_MS = 250L
        internal const val AUDIO_CLOCK_BLEND_ALPHA = 0.25f
        internal const val UNANNOUNCED_JUMP_CONFIRM_TICKS = 3

        internal const val HARD_SEEK_DRIFT_MS = 700L
        internal const val LANDING_SEEK_DRIFT_MS = 320L
        internal const val HARD_SEEK_CONFIRM_TICKS = 2
        internal const val SEEK_COOLDOWN_MS = 1_800L
        internal const val DISCONTINUITY_SEEK_DRIFT_MS = 120L

        internal const val PAUSED_SEEK_DRIFT_MS = 40L
        internal const val PAUSED_SEEK_COOLDOWN_MS = 120L
        internal const val ENDED_REWIND_MARGIN_MS = 100L

        internal const val INITIAL_SEEK_LEAD_MS = 120L
        internal const val MAX_SEEK_LEAD_MS = 250L

        internal const val IGNORE_DRIFT_MS = 65f
        internal const val DRIFT_EMA_KEEP = 0.65f
        internal const val DRIFT_EMA_NEW = 0.35f
        internal const val NUDGE_DIVISOR = 1_500f
        internal const val MAX_NUDGE = 0.06f

        internal const val SPEED_UPDATE_THRESHOLD = 0.015f
        internal const val BASE_SPEED_SNAP_THRESHOLD = 0.005f
    }
}
