package com.music.bitchord.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.music.bitchord.playback.audio.AudioBlock
import com.music.bitchord.rust.ReChordDspNative
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * Mid/side stereo widener with delayed, low-passed cross-feed backed by Rust
 * `rechord_dsp::spatial::SpatialEngine` via zero-copy JNI (zero Kotlin DSP fallback).
 */
@UnstableApi
class SpatialAudioProcessor : BaseAudioProcessor() {

    @Volatile
    var enabled: Boolean = false

    private val handle = AtomicLong(ReChordDspNative.createSpatial())

    internal fun nativeHandle(): Long = handle.get()

    /**
     * Configures the Float32 DSP engine for [sampleRate] and [channelCount].
     */
    fun configure(sampleRate: Int, channelCount: Int) {
        val h = ensureHandle()
        ReChordDspNative.configureSpatial(h, sampleRate, channelCount)
    }

    /**
     * Processes interleaved Float32 audio samples in [block] in-place.
     * Preserves dynamic headroom without clamping to [-1.0f, +1.0f].
     */
    fun process(block: AudioBlock) {
        if (!enabled || block.frameCount == 0 || block.channelCount != 2) return
        val h = handle.get()
        if (h == 0L) return
        ReChordDspNative.processSpatialFloat(h, true, block.samples, block.frameCount, 2)
    }

    /**
     * Stereo 16-bit only: returns [AudioProcessor.AudioFormat.NOT_SET] for mono or multichannel
     * so Media3 routes around this processor rather than failing the sink.
     */
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        return inputAudioFormat
    }

    override fun onFlush() {
        ReChordDspNative.flushSpatial(handle.get())
    }

    override fun onReset() {
        ReChordDspNative.resetSpatial(handle.get())
    }

    override fun queueInput(inputBuffer: java.nio.ByteBuffer) {
        val frameCount = inputBuffer.remaining() / BYTES_PER_FRAME
        if (frameCount == 0) return
        val outputBuffer = replaceOutputBuffer(frameCount * BYTES_PER_FRAME)

        if (!enabled) {
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            return
        }

        inputBuffer.order(ByteOrder.nativeOrder())
        outputBuffer.order(ByteOrder.nativeOrder())
        val h = handle.get()
        if (h == 0L) {
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            return
        }
        ReChordDspNative.processSpatialPcm16(h, true, inputBuffer, outputBuffer, frameCount)
        outputBuffer.flip()
    }

    fun release() {
        val h = handle.getAndSet(0L)
        if (h != 0L) ReChordDspNative.destroySpatial(h)
    }

    @Suppress("removal", "DEPRECATION")
    protected fun finalize() {
        release()
    }

    private fun ensureHandle(): Long {
        val existing = handle.get()
        if (existing != 0L) return existing
        val created = ReChordDspNative.createSpatial()
        return if (handle.compareAndSet(0L, created)) {
            created
        } else {
            ReChordDspNative.destroySpatial(created)
            handle.get()
        }
    }

    private companion object {
        const val BYTES_PER_FRAME = 4 // stereo, 16-bit
    }
}
