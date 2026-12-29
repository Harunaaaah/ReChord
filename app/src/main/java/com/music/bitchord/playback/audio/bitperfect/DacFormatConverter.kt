/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.playback.audio.bitperfect

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.music.bitchord.rust.ReChordDspNative
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * Fits a track to a DAC that cannot take it as it is: a 96 kHz/24-bit file on
 * a DAC that stops at 48 kHz/16-bit. Backed by Rust `rechord_dsp::dac_converter`
 * (Kaiser-windowed rational polyphase sinc resampler + seeded TPDF dither) via
 * zero-copy DirectByteBuffer JNI with zero Kotlin DSP fallback.
 */
@OptIn(UnstableApi::class)
internal class DacFormatConverter(
    encoding: Int,
    channels: Int,
    inputRate: Int,
    outputRate: Int,
    validBits: Int,
    containerBits: Int,
    outputChannels: Int = channels,
    wireIsFloat: Boolean = false,
) : AutoCloseable {

    private val handle = AtomicLong(
        ReChordDspNative.createDacConverter(
            encodingId = toNativeEncodingId(encoding),
            channels = channels,
            inputRate = inputRate,
            outputRate = outputRate,
            validBits = validBits,
            containerBits = containerBits,
            outputChannels = outputChannels,
            wireIsFloat = wireIsFloat,
        ),
    )

    /** Converts until [input] has no whole frame left or [output] has no room for one. */
    fun process(input: ByteBuffer, output: ByteBuffer) {
        val h = handle.get()
        if (h == 0L) return
        output.order(ByteOrder.LITTLE_ENDIAN)
        ReChordDspNative.processDacConverter(h, input, output)
    }

    /**
     * After the last input: writes the frames still inside the filter, which
     * otherwise would cut off the end of the track. Returns true once none are left.
     */
    fun drain(output: ByteBuffer): Boolean {
        val h = handle.get()
        if (h == 0L) return true
        output.order(ByteOrder.LITTLE_ENDIAN)
        return ReChordDspNative.drainDacConverter(h, output)
    }

    fun reset() {
        val h = handle.get()
        if (h != 0L) ReChordDspNative.resetDacConverter(h)
    }

    override fun close() {
        val h = handle.getAndSet(0L)
        if (h != 0L) ReChordDspNative.destroyDacConverter(h)
    }

    @Suppress("removal", "DEPRECATION")
    protected fun finalize() {
        close()
    }

    companion object {
        /** Whether the ratio is simple enough to tabulate; 44.1 to 48 kHz needs 160 phases. */
        fun canResample(inputRate: Int, outputRate: Int): Boolean =
            ReChordDspNative.canResampleDac(inputRate, outputRate)

        private fun toNativeEncodingId(encoding: Int): Int = when (encoding) {
            C.ENCODING_PCM_16BIT -> ReChordDspNative.DAC_ENCODING_PCM_16_LE
            C.ENCODING_PCM_16BIT_BIG_ENDIAN -> ReChordDspNative.DAC_ENCODING_PCM_16_BE
            C.ENCODING_PCM_24BIT -> ReChordDspNative.DAC_ENCODING_PCM_24_LE
            C.ENCODING_PCM_24BIT_BIG_ENDIAN -> ReChordDspNative.DAC_ENCODING_PCM_24_BE
            C.ENCODING_PCM_32BIT -> ReChordDspNative.DAC_ENCODING_PCM_32_LE
            C.ENCODING_PCM_32BIT_BIG_ENDIAN -> ReChordDspNative.DAC_ENCODING_PCM_32_BE
            C.ENCODING_PCM_FLOAT -> ReChordDspNative.DAC_ENCODING_PCM_FLOAT_LE
            else -> throw IllegalArgumentException("Unsupported PCM encoding: $encoding")
        }
    }
}
