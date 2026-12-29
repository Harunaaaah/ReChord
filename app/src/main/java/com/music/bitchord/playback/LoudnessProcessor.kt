package com.music.bitchord.playback

import com.music.bitchord.playback.audio.AudioBlock
import com.music.bitchord.rust.ReChordDspNative
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Per-player loudness normalization, crossfade blend trim, and peak catcher limiter backed by
 * Rust `rechord_dsp::loudness::LoudnessEngine` via zero-copy JNI (zero Kotlin DSP fallback).
 */
class LoudnessProcessor {

    /** Linear gain for a media id: 1 when unknown or normalization is off. Must be thread-safe. */
    @Volatile
    var gainFor: (String) -> Float = { 1f }

    /** The track this chain is currently processing. */
    @Volatile
    var mediaId: String? = null

    /** The track that follows [mediaId] gaplessly on this player, if any. */
    @Volatile
    var nextMediaId: String? = null

    @Volatile
    private var trimTarget = 1f

    /** Keeps the limiter running even with no gain of this stage's own to apply. */
    var holdLimiter = false

    private val handle = AtomicLong(ReChordDspNative.createLoudness())
    private val pendingSnap = AtomicBoolean(true)

    private var sampleRate = 0
    private var channelCount = 0
    private var active = false

    internal fun nativeHandle(): Long = handle.get()

    internal fun resolveTargetGain(): Float =
        mediaId?.let { runCatching { gainFor(it) }.getOrNull() } ?: 1f

    internal fun blendTrimTarget(): Float = trimTarget

    internal fun consumePendingSnap(): Boolean = pendingSnap.getAndSet(false)

    internal fun needsRun(targetGain: Float): Boolean =
        holdLimiter || targetGain != 1f || trimTarget < 1f || active

    internal fun updateActive(touched: Boolean) {
        active = touched
    }

    /** Points this chain at a track, and the one after it. Called from the app thread. */
    fun track(mediaId: String?, nextMediaId: String?) {
        this.mediaId = mediaId
        this.nextMediaId = nextMediaId
    }

    /** Headroom taken off this track while it overlaps another: 1 between transitions. */
    fun setBlendTrim(value: Float) {
        trimTarget = value.coerceIn(MIN_TRIM, 1f)
    }

    fun onStreamBoundary() {
        nextMediaId?.let { mediaId = it }
        pendingSnap.set(true)
    }

    fun configure(sampleRate: Int, channelCount: Int) {
        this.sampleRate = sampleRate
        this.channelCount = channelCount
        val h = ensureHandle()
        ReChordDspNative.configureLoudness(h, sampleRate, channelCount)
        pendingSnap.set(true)
        active = false
    }

    fun flush() {
        ReChordDspNative.flushLoudness(handle.get())
        pendingSnap.set(true)
        active = false
    }

    fun reset() {
        ReChordDspNative.resetLoudness(handle.get())
        sampleRate = 0
        channelCount = 0
        pendingSnap.set(true)
        active = false
    }

    fun process(block: AudioBlock) {
        val frames = block.frameCount
        val channels = channelCount
        if (frames == 0 || channels < 1 || sampleRate <= 0) return

        val targetGain = resolveTargetGain()
        val snapNow = pendingSnap.getAndSet(false)
        if (!holdLimiter && targetGain == 1f && trimTarget >= 1f && !active) {
            return
        }
        val h = handle.get()
        if (h == 0L) return
        active = ReChordDspNative.processLoudnessFloat(
            handle = h,
            samples = block.samples,
            frameCount = frames,
            channelCount = channels,
            targetGain = targetGain,
            targetTrim = trimTarget,
            holdLimiter = holdLimiter,
            snapOverride = snapNow,
        )
    }

    fun release() {
        val h = handle.getAndSet(0L)
        if (h != 0L) ReChordDspNative.destroyLoudness(h)
    }

    @Suppress("removal", "DEPRECATION")
    protected fun finalize() {
        release()
    }

    private fun ensureHandle(): Long {
        val existing = handle.get()
        if (existing != 0L) return existing
        val created = ReChordDspNative.createLoudness()
        return if (handle.compareAndSet(0L, created)) {
            created
        } else {
            ReChordDspNative.destroyLoudness(created)
            handle.get()
        }
    }

    companion object {
        private const val MIN_TRIM = 0.5f
    }
}
