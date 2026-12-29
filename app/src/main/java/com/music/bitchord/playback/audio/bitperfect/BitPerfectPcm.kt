/*
 * Copyright (C) 2026 BitChord Project
 *
 * Adapted from Mornye (https://github.com/mornyeapp/Mornye),
 * android/app/src/main/kotlin/com/zarz/mornye/BitPerfectPcm.kt,
 * Copyright 2026 zarzet.
 *
 * SPDX-License-Identifier: LGPL-3.0-only
 */
package com.music.bitchord.playback.audio.bitperfect

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.music.bitchord.rust.ReChordDspNative
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Lossless PCM representation changes and bit-perfect gain helpers.
 *
 * Policy helpers (bit-depth/sample-rate selection, software gain curve) remain in
 * Kotlin; all per-sample PCM conversion and gain loops run in Rust (`rechord-dsp::pcm`)
 * via zero-copy `DirectByteBuffer` / array-slice JNI as the sole source of truth.
 */
@OptIn(UnstableApi::class)
internal object BitPerfectPcm {

    private val INTEGER_BITS = listOf(16, 24, 32)

    /** For an output that won't say what it runs at until it is asked to open. */
    val STANDARD_RATES = listOf(44100, 48000, 88200, 96000, 176400, 192000, 352800, 384000, 705600, 768000)

    /** The narrowest supported integer depth that loses nothing of [sourceBits]. */
    fun outputBits(sourceBits: Int, supported: Collection<Int>): Int? =
        supported.filter { it in INTEGER_BITS && it >= sourceBits }.minOrNull()

    /** [outputBits], or failing that the deepest the DAC has, which [DacFormatConverter] then fits the track to. */
    fun dacBits(sourceBits: Int, supported: Collection<Int>): Int? =
        outputBits(sourceBits, supported) ?: supported.filter { it in INTEGER_BITS }.maxOrNull()

    /**
     * The rates to try for a track of [source] Hz, best first, out of those
     * [offered].
     */
    fun rankRates(source: Int, offered: Collection<Int>): List<Int> {
        fun family(rate: Int) = rate % 11025 == 0
        return offered.distinct()
            .filter { it == source || DacFormatConverter.canResample(source, it) }
            .sortedWith(
                compareBy<Int> {
                    when {
                        it == source -> 0
                        family(it) == family(source) && it > source -> 1
                        family(it) == family(source) -> 2
                        it > source -> 3
                        else -> 4
                    }
                }.thenBy { if (it > source) it else -it },
            )
    }

    /** How many bits an output needs to carry [encoding] without loss, or null when unsupported. */
    fun sourceBits(encoding: Int): Int? = when (encoding) {
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 24
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> 32
        else -> null
    }

    fun bytesPerSample(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 2
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 4
        else -> 0
    }

    /**
     * Writes as many whole frames of [input] as fit in [output], as
     * little-endian integer PCM of [outputBits]. Both buffers advance by what
     * was converted. Returns false when any converted sample could not be
     * carried exactly.
     */
    fun convert(
        input: ByteBuffer,
        encoding: Int,
        channelCount: Int,
        outputBits: Int,
        output: ByteBuffer,
        outputChannels: Int = channelCount,
    ): Boolean {
        val encodingId = toNativeEncodingId(encoding)
        val inBytes = bytesPerSample(encoding)
        val sourceBits = requireNotNull(sourceBits(encoding)) { "Unsupported PCM encoding $encoding" }
        require(outputBits in INTEGER_BITS && outputBits >= sourceBits) { "Output would reduce precision" }
        require(outputChannels == channelCount || (channelCount == 1 && outputChannels == 2)) {
            "Unsupported channel conversion $channelCount -> $outputChannels"
        }
        output.order(ByteOrder.LITTLE_ENDIAN)
        return ReChordDspNative.bitPerfectConvert(
            input = input,
            encodingId = encodingId,
            inChannels = channelCount,
            outputBits = outputBits,
            output = output,
            outChannels = outputChannels,
            inBytesPerSample = inBytes,
        )
    }

    /**
     * Writes as many whole frames of [input] as fit in [output], as
     * little-endian IEEE-754 32-bit float PCM.
     */
    fun convertToFloat(
        input: ByteBuffer,
        encoding: Int,
        channelCount: Int,
        output: ByteBuffer,
        outputChannels: Int = channelCount,
    ): Boolean {
        val encodingId = toNativeEncodingId(encoding)
        val inBytes = bytesPerSample(encoding)
        require(inBytes > 0) { "Unsupported PCM encoding $encoding" }
        require(outputChannels == channelCount || (channelCount == 1 && outputChannels == 2)) {
            "Unsupported channel conversion $channelCount -> $outputChannels"
        }
        output.order(ByteOrder.LITTLE_ENDIAN)
        return ReChordDspNative.bitPerfectConvertToFloat(
            input = input,
            encodingId = encodingId,
            inChannels = channelCount,
            output = output,
            outChannels = outputChannels,
            inBytesPerSample = inBytes,
        )
    }

    /** Scales [bytes] of little-endian IEEE-754 float32 PCM from [input] into [output] by [gain]. */
    internal fun applyFloatGain(
        input: ByteBuffer,
        inputStart: Int,
        output: ByteBuffer,
        outputStart: Int,
        bytes: Int,
        gain: Double,
    ) {
        ReChordDspNative.bitPerfectApplyFloatGain(input, inputStart, output, outputStart, bytes, gain)
    }

    /** How far below full the lowest software volume lies. */
    internal const val SOFTWARE_TRAVEL_DB = 60.0

    /** The linear gain a software volume [level] stands for: [SOFTWARE_TRAVEL_DB] of travel, silent at zero. */
    internal fun softwareGain(level: Float): Double =
        if (level <= 0f) 0.0 else Math.pow(10.0, (level - 1.0) * SOFTWARE_TRAVEL_DB / 20.0)

    /**
     * Scales [bytes] of little-endian integer PCM from [input] into [output],
     * which may be the same buffer. Both offsets are absolute; positions do not move.
     */
    internal fun applyGain(
        input: ByteBuffer,
        inputStart: Int,
        output: ByteBuffer,
        outputStart: Int,
        bytes: Int,
        outputBits: Int,
        validBits: Int,
        gain: Double,
    ) {
        ReChordDspNative.bitPerfectApplyIntGain(
            input = input,
            inputStart = inputStart,
            output = output,
            outputStart = outputStart,
            bytes = bytes,
            outputBits = outputBits,
            validBits = validBits,
            gain = gain,
        )
    }

    internal fun byteOrder(encoding: Int): ByteOrder =
        if (isBigEndian(encoding)) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN

    private fun isBigEndian(encoding: Int): Boolean =
        encoding == C.ENCODING_PCM_16BIT_BIG_ENDIAN ||
            encoding == C.ENCODING_PCM_24BIT_BIG_ENDIAN ||
            encoding == C.ENCODING_PCM_32BIT_BIG_ENDIAN

    private fun toNativeEncodingId(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT -> ReChordDspNative.DAC_ENCODING_PCM_16_LE
        C.ENCODING_PCM_16BIT_BIG_ENDIAN -> ReChordDspNative.DAC_ENCODING_PCM_16_BE
        C.ENCODING_PCM_24BIT -> ReChordDspNative.DAC_ENCODING_PCM_24_LE
        C.ENCODING_PCM_24BIT_BIG_ENDIAN -> ReChordDspNative.DAC_ENCODING_PCM_24_BE
        C.ENCODING_PCM_32BIT -> ReChordDspNative.DAC_ENCODING_PCM_32_LE
        C.ENCODING_PCM_32BIT_BIG_ENDIAN -> ReChordDspNative.DAC_ENCODING_PCM_32_BE
        C.ENCODING_PCM_FLOAT -> ReChordDspNative.DAC_ENCODING_PCM_FLOAT_LE
        else -> throw IllegalArgumentException("Unsupported PCM encoding $encoding")
    }
}
