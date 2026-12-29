package com.music.bitchord.playback.audio

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.music.bitchord.rust.ReChordDspNative
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import com.music.bitchord.playback.EqCurve
import com.music.bitchord.playback.FilterKind

/**
 * 10/12/20-band parametric & graphic trapezoidal SVF equalizer, tone controls, preamp and
 * left/right balance backed by Rust `rechord_dsp::eq::EqualizerEngine` via zero-copy JNI
 * (zero Kotlin DSP fallback).
 */
@UnstableApi
class EqualizerProcessor : BaseAudioProcessor() {

    private class TuningSnapshot(
        val generation: Long,
        val enabled: Boolean,
        val gainsDb: FloatArray?,
        val qs: FloatArray?,
        val kinds: IntArray?,
        val freqsHz: FloatArray?,
        val preampDb: Float,
        val balance: Float,
    ) {
        companion object {
            val OFF = TuningSnapshot(0L, false, null, null, null, null, 0f, 0f)
        }
    }

    private val handle = AtomicLong(ReChordDspNative.createEqualizer())
    private val generationCounter = AtomicLong(0L)

    @Volatile
    private var target: TuningSnapshot = TuningSnapshot.OFF

    private var appliedGeneration: Long = -1L
    private var channelCount = 0
    private var sampleRate = 0

    /** Whether peak limiting is engaged when the equaliser is shaping the signal. */
    @Volatile
    var limiterEnabled: Boolean = true

    /**
     * Whether the last float block came out altered. Read by [com.music.bitchord.playback.audio.DspChain]
     * on the audio thread to keep the end-of-chain limiter engaged.
     */
    var isShaping: Boolean = false
        private set

    internal fun nativeHandle(): Long = handle.get()

    internal fun updateShapingFromChain(shaping: Boolean) {
        isShaping = shaping
    }

    internal fun needsRun(): Boolean {
        val snap = target
        return snap.generation != appliedGeneration || snap.enabled || isShaping
    }

    internal fun syncTargetOnAudioThread() {
        val snap = target
        if (snap.generation == appliedGeneration) return
        val h = handle.get()
        if (h == 0L) return
        ReChordDspNative.setEqualizerTarget(
            handle = h,
            enabled = snap.enabled,
            gainsDb = snap.gainsDb,
            qs = snap.qs,
            kinds = snap.kinds,
            freqsHz = snap.freqsHz,
            preampDb = snap.preampDb,
            balance = snap.balance,
        )
        appliedGeneration = snap.generation
    }

    /**
     * Aims the equaliser. Called from the settings/app thread; synced lock-free on the audio
     * thread at the next block boundary.
     */
    fun setTuning(enabled: Boolean, curve: EqCurve, balance: Float) {
        val gen = generationCounter.incrementAndGet()
        target = if (!enabled) {
            TuningSnapshot(gen, false, null, null, null, null, 0f, 0f)
        } else {
            val kinds = curve.kinds?.let { arr ->
                IntArray(arr.size) { i ->
                    when (arr[i]) {
                        FilterKind.BELL -> 0
                        FilterKind.LOW_SHELF -> 1
                        FilterKind.HIGH_SHELF -> 2
                    }
                }
            }
            TuningSnapshot(
                generation = gen,
                enabled = true,
                gainsDb = curve.gainsDb.copyOf(),
                qs = curve.qs.copyOf(),
                kinds = kinds,
                freqsHz = curve.frequenciesHz?.copyOf(),
                preampDb = curve.preampDb,
                balance = balance.coerceIn(-1f, 1f),
            )
        }
    }

    val isEnabled: Boolean
        get() = target.enabled

    /**
     * Configures the Float32 DSP engine for [sampleRate] and [channelCount].
     */
    fun configure(sampleRate: Int, channelCount: Int) {
        this.sampleRate = sampleRate
        this.channelCount = channelCount
        val h = ensureHandle()
        syncTargetOnAudioThread()
        ReChordDspNative.configureEqualizer(h, sampleRate, channelCount)
    }

    /**
     * Processes interleaved Float32 audio samples in [block] in-place.
     * Preserves dynamic headroom without clamping to [-1.0f, +1.0f].
     */
    fun process(block: AudioBlock) {
        val frameCount = block.frameCount
        if (frameCount == 0 || channelCount < 1 || sampleRate <= 0) return
        if (!needsRun()) {
            isShaping = false
            return
        }
        val h = handle.get()
        if (h == 0L) return
        syncTargetOnAudioThread()
        isShaping = ReChordDspNative.processEqualizerFloat(h, block.samples, frameCount, channelCount)
    }

    /** 16-bit PCM, any channel count. */
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount < 1) {
            Log.w(
                TAG,
                "Equaliser inactive: encoding=${inputAudioFormat.encoding} " +
                    "channels=${inputAudioFormat.channelCount} is not 16-bit PCM",
            )
            return AudioProcessor.AudioFormat.NOT_SET
        }
        configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        return inputAudioFormat
    }

    override fun onFlush() {
        syncTargetOnAudioThread()
        ReChordDspNative.flushEqualizer(handle.get())
    }

    override fun onReset() {
        ReChordDspNative.resetEqualizer(handle.get())
        isShaping = false
        channelCount = 0
        sampleRate = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerFrame = BYTES_PER_SAMPLE * channelCount
        if (bytesPerFrame == 0) return
        val frameCount = inputBuffer.remaining() / bytesPerFrame
        if (frameCount == 0) return
        val outputBuffer = replaceOutputBuffer(frameCount * bytesPerFrame)

        val h = handle.get()
        if (h == 0L) {
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            return
        }
        syncTargetOnAudioThread()
        inputBuffer.order(ByteOrder.nativeOrder())
        outputBuffer.order(ByteOrder.nativeOrder())
        ReChordDspNative.processEqualizerPcm16(
            handle = h,
            input = inputBuffer,
            output = outputBuffer,
            frameCount = frameCount,
            channelCount = channelCount,
            limiterEnabled = limiterEnabled,
        )
        outputBuffer.flip()
    }

    fun release() {
        val h = handle.getAndSet(0L)
        if (h != 0L) ReChordDspNative.destroyEqualizer(h)
    }

    @Suppress("removal", "DEPRECATION")
    protected fun finalize() {
        release()
    }

    private fun ensureHandle(): Long {
        val existing = handle.get()
        if (existing != 0L) return existing
        val created = ReChordDspNative.createEqualizer()
        return if (handle.compareAndSet(0L, created)) {
            appliedGeneration = -1L
            created
        } else {
            ReChordDspNative.destroyEqualizer(created)
            handle.get()
        }
    }

    companion object {
        private const val TAG = "BitChordEqualizer"
        private const val BYTES_PER_SAMPLE = 2
    }
}
