package com.music.bitchord.playback.audio

import com.music.bitchord.rust.ReChordDspNative
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * The spectrum of what one audio output is playing, kept by its place in the stream so it can be
 * read back at the moment the listener hears it. Backed by Rust `rechord_dsp::spectrum::HeardSpectrumEngine`
 * (`rustfft` 512-pt FFT + 120 Hz Butterworth bass biquad) with zero Kotlin DSP fallback.
 *
 * Uses a [ReentrantReadWriteLock] so concurrent UI reads and audio-thread observations share the
 * read lock with zero mutual blocking while [close] takes the write lock to prevent use-after-free.
 */
class HeardSpectrum : AutoCloseable {

    private val lifecycleLock = ReentrantReadWriteLock()
    private var handle: Long = ReChordDspNative.createSpectrum()

    /** Analyses [frames] interleaved frames whose first one plays at [timeUs]. */
    fun observe(samples: FloatArray, channelCount: Int, frames: Int, sampleRate: Int, timeUs: Long) {
        if (frames <= 0 || channelCount <= 0 || sampleRate <= 0) return
        lifecycleLock.read {
            val h = handle
            if (h == 0L) return
            ReChordDspNative.observeSpectrum(h, samples, channelCount, frames, sampleRate, timeUs)
        }
    }

    /** The output is playing [streamUs] right now, on [observe]'s timeline. */
    fun heardAt(streamUs: Long, nowNs: Long = System.nanoTime()) {
        lifecycleLock.read {
            val h = handle
            if (h == 0L) return
            ReChordDspNative.spectrumHeard(h, streamUs, nowNs)
        }
    }

    /** Drops everything: the stream was flushed, so what was queued will never be heard. */
    fun clear() {
        lifecycleLock.read {
            val h = handle
            if (h == 0L) return
            ReChordDspNative.clearSpectrum(h)
        }
    }

    /** Copies the bands being heard into [out]; false when nothing is known about this moment. */
    fun read(out: FloatArray, nowNs: Long = System.nanoTime()): Boolean = lifecycleLock.read {
        val h = handle
        if (h == 0L) false else ReChordDspNative.readSpectrum(h, out, nowNs)
    }

    /** The bass being heard, 0..1, or -1 when nothing is known about this moment. */
    fun readBass(nowNs: Long = System.nanoTime()): Float = lifecycleLock.read {
        val h = handle
        if (h == 0L) -1f else ReChordDspNative.readSpectrumBass(h, nowNs)
    }

    /** The mean level of bands [from]..[to] being heard, or -1 when nothing is known about this moment. */
    fun readMean(from: Int, to: Int, nowNs: Long = System.nanoTime()): Float = lifecycleLock.read {
        val h = handle
        if (h == 0L) -1f else ReChordDspNative.readSpectrumMean(h, from, to, nowNs)
    }

    override fun close() {
        val h = lifecycleLock.write {
            val old = handle
            handle = 0L
            old
        }
        if (h != 0L) ReChordDspNative.destroySpectrum(h)
    }

    @Suppress("removal", "DEPRECATION")
    protected fun finalize() {
        close()
    }

    companion object {
        const val BAND_COUNT = 24
    }
}
