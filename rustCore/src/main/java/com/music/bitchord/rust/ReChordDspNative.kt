package com.music.bitchord.rust

import java.nio.ByteBuffer

/**
 * Raw zero-copy JNI bridge into `rechord-dsp` inside `librechord_core.so`.
 *
 * All `external` methods are `private` with public validated wrappers (per Android JNI security
 * guidelines). Rust is the sole source of truth — zero Kotlin DSP fallbacks.
 */
object ReChordDspNative {

    const val CHAIN_FLAG_TOUCHED: Int = 1 shl 0
    const val CHAIN_FLAG_EQ_SHAPING: Int = 1 shl 1
    const val CHAIN_FLAG_TRANSITION_FILTERING: Int = 1 shl 2
    const val CHAIN_FLAG_TRANSITION_ECHOING: Int = 1 shl 3

    const val TRANSITION_FLAG_FILTERING: Int = 1 shl 0
    const val TRANSITION_FLAG_ECHOING: Int = 1 shl 1

    const val DAC_ENCODING_PCM_16_LE = 0
    const val DAC_ENCODING_PCM_16_BE = 1
    const val DAC_ENCODING_PCM_24_LE = 2
    const val DAC_ENCODING_PCM_24_BE = 3
    const val DAC_ENCODING_PCM_32_LE = 4
    const val DAC_ENCODING_PCM_32_BE = 5
    const val DAC_ENCODING_PCM_FLOAT_LE = 6

    private fun requireLoaded() {
        check(ReChordNative.ensureLoaded()) {
            "ReChord native Rust core (librechord_core) failed to load"
        }
    }

    // ── SpatialAudioProcessor ────────────────────────────────────────────────

    fun createSpatial(): Long {
        requireLoaded()
        val h = spatialCreate()
        check(h != 0L) { "Failed to create Rust SpatialEngine" }
        return h
    }

    fun configureSpatial(handle: Long, sampleRate: Int, channelCount: Int) {
        if (handle == 0L) return
        spatialConfigure(handle, sampleRate, channelCount)
    }

    fun flushSpatial(handle: Long) {
        if (handle == 0L) return
        spatialFlush(handle)
    }

    fun resetSpatial(handle: Long) {
        if (handle == 0L) return
        spatialReset(handle)
    }

    fun processSpatialFloat(
        handle: Long,
        enabled: Boolean,
        samples: FloatArray,
        frameCount: Int,
        channelCount: Int,
    ): Boolean {
        if (handle == 0L || !enabled || frameCount <= 0 || channelCount != 2) return false
        val needed = frameCount.toLong() * 2L
        require(needed <= samples.size) { "Float buffer too small: ${samples.size} < $needed" }
        return spatialProcessFloat(handle, true, samples, frameCount, 2)
    }

    fun processSpatialPcm16(
        handle: Long,
        enabled: Boolean,
        input: ByteBuffer,
        output: ByteBuffer,
        frameCount: Int,
    ) {
        if (handle == 0L || frameCount <= 0) return
        val bytes = frameCount * 4
        require(input.remaining() >= bytes && output.remaining() >= bytes)
        if (input.isDirect && output.isDirect) {
            spatialProcessPcm16Direct(handle, enabled, input, input.position(), output, output.position(), frameCount)
            input.position(input.position() + bytes)
            output.position(output.position() + bytes)
        } else {
            val inArr = ByteArray(bytes)
            input.get(inArr)
            val outArr = ByteArray(bytes)
            spatialProcessPcm16Bytes(handle, enabled, inArr, 0, outArr, 0, frameCount)
            output.put(outArr)
        }
    }

    fun destroySpatial(handle: Long) {
        if (handle != 0L) spatialDestroy(handle)
    }

    // ── EqualizerProcessor ───────────────────────────────────────────────────

    fun createEqualizer(): Long {
        requireLoaded()
        val h = eqCreate()
        check(h != 0L) { "Failed to create Rust EqualizerEngine" }
        return h
    }

    fun setEqualizerTarget(
        handle: Long,
        enabled: Boolean,
        gainsDb: FloatArray?,
        qs: FloatArray?,
        kinds: IntArray?,
        freqsHz: FloatArray?,
        preampDb: Float,
        balance: Float,
    ) {
        if (handle == 0L) return
        eqSetTarget(handle, enabled, gainsDb, qs, kinds, freqsHz, preampDb, balance)
    }

    fun configureEqualizer(handle: Long, sampleRate: Int, channelCount: Int) {
        if (handle == 0L) return
        eqConfigure(handle, sampleRate, channelCount)
    }

    fun flushEqualizer(handle: Long) {
        if (handle == 0L) return
        eqFlush(handle)
    }

    fun resetEqualizer(handle: Long) {
        if (handle == 0L) return
        eqReset(handle)
    }

    fun processEqualizerFloat(
        handle: Long,
        samples: FloatArray,
        frameCount: Int,
        channelCount: Int,
    ): Boolean {
        if (handle == 0L || frameCount <= 0 || channelCount <= 0) return false
        val needed = frameCount.toLong() * channelCount.toLong()
        require(needed <= samples.size) { "Float buffer too small: ${samples.size} < $needed" }
        return eqProcessFloat(handle, samples, frameCount, channelCount)
    }

    fun processEqualizerPcm16(
        handle: Long,
        input: ByteBuffer,
        output: ByteBuffer,
        frameCount: Int,
        channelCount: Int,
        limiterEnabled: Boolean,
    ) {
        if (handle == 0L || frameCount <= 0 || channelCount <= 0) return
        val bytes = frameCount * channelCount * 2
        require(input.remaining() >= bytes && output.remaining() >= bytes)
        if (input.isDirect && output.isDirect) {
            eqProcessPcm16Direct(
                handle,
                input,
                input.position(),
                output,
                output.position(),
                frameCount,
                channelCount,
                limiterEnabled,
            )
            input.position(input.position() + bytes)
            output.position(output.position() + bytes)
        } else {
            val inArr = ByteArray(bytes)
            input.get(inArr)
            val outArr = ByteArray(bytes)
            eqProcessPcm16Bytes(handle, inArr, 0, outArr, 0, frameCount, channelCount, limiterEnabled)
            output.put(outArr)
        }
    }

    fun destroyEqualizer(handle: Long) {
        if (handle != 0L) eqDestroy(handle)
    }

    // ── TransitionFilterProcessor + Echo ─────────────────────────────────────

    fun allocFloatBuffer(len: Int): Long {
        requireLoaded()
        if (len <= 0) return 0L
        return floatBufAlloc(len)
    }

    fun destroyFloatBuffer(handle: Long) {
        if (handle != 0L) floatBufDestroy(handle)
    }

    fun createTransition(): Long {
        requireLoaded()
        val h = transitionCreate()
        check(h != 0L) { "Failed to create Rust TransitionFilterEngine" }
        return h
    }

    fun setTransitionCutoffs(handle: Long, lowPassHz: Float, highPassHz: Float) {
        if (handle == 0L) return
        transitionSetCutoffs(handle, lowPassHz, highPassHz)
    }

    fun syncTransitionEcho(
        handle: Long,
        engaged: Boolean,
        delaySeconds: Float,
        send: Float,
        dry: Float,
        generation: Long,
        pendingRingHandle: Long,
    ): Long {
        if (handle == 0L) {
            if (pendingRingHandle != 0L) floatBufDestroy(pendingRingHandle)
            return 0L
        }
        return transitionSyncEcho(handle, engaged, delaySeconds, send, dry, generation, pendingRingHandle)
    }

    fun configureTransition(handle: Long, sampleRate: Int, channelCount: Int) {
        if (handle == 0L) return
        transitionConfigure(handle, sampleRate, channelCount)
    }

    fun flushTransition(handle: Long) {
        if (handle == 0L) return
        transitionFlush(handle)
    }

    fun resetTransition(handle: Long) {
        if (handle == 0L) return
        transitionReset(handle)
    }

    fun processTransitionFloat(
        handle: Long,
        samples: FloatArray,
        frameCount: Int,
        channelCount: Int,
    ): Int {
        if (handle == 0L || frameCount <= 0 || channelCount <= 0) return 0
        val needed = frameCount.toLong() * channelCount.toLong()
        require(needed <= samples.size) { "Float buffer too small: ${samples.size} < $needed" }
        return transitionProcessFloat(handle, samples, frameCount, channelCount)
    }

    fun processTransitionPcm16(
        handle: Long,
        input: ByteBuffer,
        output: ByteBuffer,
        frameCount: Int,
        channelCount: Int,
    ) {
        if (handle == 0L || frameCount <= 0 || channelCount <= 0) return
        val bytes = frameCount * channelCount * 2
        require(input.remaining() >= bytes && output.remaining() >= bytes)
        if (input.isDirect && output.isDirect) {
            transitionProcessPcm16Direct(
                handle,
                input,
                input.position(),
                output,
                output.position(),
                frameCount,
                channelCount,
            )
            input.position(input.position() + bytes)
            output.position(output.position() + bytes)
        } else {
            val inArr = ByteArray(bytes)
            input.get(inArr)
            val outArr = ByteArray(bytes)
            transitionProcessPcm16Bytes(handle, inArr, 0, outArr, 0, frameCount, channelCount)
            output.put(outArr)
        }
    }

    fun destroyTransition(handle: Long) {
        if (handle != 0L) transitionDestroy(handle)
    }

    // ── LoudnessProcessor ────────────────────────────────────────────────────

    fun createLoudness(): Long {
        requireLoaded()
        val h = loudnessCreate()
        check(h != 0L) { "Failed to create Rust LoudnessEngine" }
        return h
    }

    fun loudnessStreamBoundary(handle: Long) {
        if (handle == 0L) return
        loudnessOnStreamBoundary(handle)
    }

    fun configureLoudness(handle: Long, sampleRate: Int, channelCount: Int) {
        if (handle == 0L) return
        loudnessConfigure(handle, sampleRate, channelCount)
    }

    fun flushLoudness(handle: Long) {
        if (handle == 0L) return
        loudnessFlush(handle)
    }

    fun resetLoudness(handle: Long) {
        if (handle == 0L) return
        loudnessReset(handle)
    }

    fun processLoudnessFloat(
        handle: Long,
        samples: FloatArray,
        frameCount: Int,
        channelCount: Int,
        targetGain: Float,
        targetTrim: Float,
        holdLimiter: Boolean,
        snapOverride: Boolean,
    ): Boolean {
        if (handle == 0L || frameCount <= 0 || channelCount <= 0) return false
        val needed = frameCount.toLong() * channelCount.toLong()
        require(needed <= samples.size) { "Float buffer too small: ${samples.size} < $needed" }
        return loudnessProcessFloat(
            handle,
            samples,
            frameCount,
            channelCount,
            targetGain,
            targetTrim,
            holdLimiter,
            snapOverride,
        )
    }

    fun destroyLoudness(handle: Long) {
        if (handle != 0L) loudnessDestroy(handle)
    }

    // ── Fused DspChain ───────────────────────────────────────────────────────

    fun processDspChainFloat(
        spatialHandle: Long,
        spatialEnabled: Boolean,
        eqHandle: Long,
        eqLimiterEnabled: Boolean,
        transitionHandle: Long,
        loudnessHandle: Long,
        loudnessTargetGain: Float,
        loudnessBlendTrim: Float,
        loudnessSnap: Boolean,
        samples: FloatArray,
        frameCount: Int,
        channelCount: Int,
    ): Int {
        if (frameCount <= 0 || channelCount <= 0) return 0
        if (spatialHandle == 0L || eqHandle == 0L || transitionHandle == 0L || loudnessHandle == 0L) return 0
        val needed = frameCount.toLong() * channelCount.toLong()
        require(needed <= samples.size) { "Float buffer too small: ${samples.size} < $needed" }
        return dspChainProcessFloat(
            spatialHandle,
            spatialEnabled,
            eqHandle,
            eqLimiterEnabled,
            transitionHandle,
            loudnessHandle,
            loudnessTargetGain,
            loudnessBlendTrim,
            loudnessSnap,
            samples,
            frameCount,
            channelCount,
        )
    }

    // ── HeardSpectrum ────────────────────────────────────────────────────────

    fun createSpectrum(): Long {
        requireLoaded()
        val h = spectrumCreate()
        check(h != 0L) { "Failed to create Rust HeardSpectrumEngine" }
        return h
    }

    fun observeSpectrum(
        handle: Long,
        samples: FloatArray,
        channelCount: Int,
        frames: Int,
        sampleRate: Int,
        timeUs: Long,
    ) {
        if (handle == 0L || frames <= 0 || channelCount <= 0 || sampleRate <= 0) return
        val needed = frames.toLong() * channelCount.toLong()
        if (needed > samples.size) return
        spectrumObserve(handle, samples, channelCount, frames, sampleRate, timeUs)
    }

    fun spectrumHeard(handle: Long, streamUs: Long, nowNs: Long) {
        if (handle == 0L) return
        spectrumHeardAt(handle, streamUs, nowNs)
    }

    fun clearSpectrum(handle: Long) {
        if (handle == 0L) return
        spectrumClear(handle)
    }

    fun readSpectrum(handle: Long, out: FloatArray, nowNs: Long): Boolean {
        if (handle == 0L || out.isEmpty()) return false
        return spectrumRead(handle, out, nowNs)
    }

    fun readSpectrumBass(handle: Long, nowNs: Long): Float {
        if (handle == 0L) return -1f
        return spectrumReadBass(handle, nowNs)
    }

    fun readSpectrumMean(handle: Long, from: Int, to: Int, nowNs: Long): Float {
        if (handle == 0L || from < 0 || to < from) return -1f
        return spectrumReadMean(handle, from, to, nowNs)
    }

    fun destroySpectrum(handle: Long) {
        if (handle != 0L) spectrumDestroy(handle)
    }

    // ── DacFormatConverter ───────────────────────────────────────────────────

    fun canResampleDac(inputRate: Int, outputRate: Int): Boolean {
        requireLoaded()
        return dacCanResample(inputRate, outputRate)
    }

    fun createDacConverter(
        encodingId: Int,
        channels: Int,
        inputRate: Int,
        outputRate: Int,
        validBits: Int,
        containerBits: Int,
        outputChannels: Int,
        wireIsFloat: Boolean,
    ): Long {
        requireLoaded()
        val h = dacCreate(
            encodingId,
            channels,
            inputRate,
            outputRate,
            validBits,
            containerBits,
            outputChannels,
            wireIsFloat,
        )
        check(h != 0L) {
            "Failed to create Rust DacFormatConverter ($inputRate->$outputRate Hz, $channels->$outputChannels ch)"
        }
        return h
    }

    fun resetDacConverter(handle: Long) {
        if (handle == 0L) return
        dacReset(handle)
    }

    fun processDacConverter(handle: Long, input: ByteBuffer, output: ByteBuffer) {
        if (handle == 0L) return
        val inRem = input.remaining()
        val outRem = output.remaining()
        if (inRem <= 0 || outRem <= 0) return
        val packed = if (input.isDirect && output.isDirect) {
            dacProcessDirect(handle, input, input.position(), inRem, output, output.position(), outRem)
        } else {
            val inArr = ByteArray(inRem)
            val savedPos = input.position()
            input.get(inArr)
            input.position(savedPos)
            val outArr = ByteArray(outRem)
            val p = dacProcessBytes(handle, inArr, 0, inRem, outArr, 0, outRem)
            val written = (p and 0xFFFF_FFFFL).toInt()
            if (written > 0) output.put(outArr, 0, written)
            val consumed = (p ushr 32).toInt()
            input.position(savedPos + consumed)
            return
        }
        val consumed = (packed ushr 32).toInt()
        val written = (packed and 0xFFFF_FFFFL).toInt()
        if (consumed > 0) input.position(input.position() + consumed)
        if (written > 0) output.position(output.position() + written)
    }

    fun drainDacConverter(handle: Long, output: ByteBuffer): Boolean {
        if (handle == 0L) return true
        val outRem = output.remaining()
        if (output.isDirect) {
            val packed = dacDrainDirect(handle, output, output.position(), outRem)
            val written = (packed and 0xFFFF_FFFFL).toInt()
            val drained = (packed ushr 32) != 0L
            if (written > 0) output.position(output.position() + written)
            return drained
        } else {
            val outArr = ByteArray(outRem)
            val packed = dacDrainBytes(handle, outArr, 0, outRem)
            val written = (packed and 0xFFFF_FFFFL).toInt()
            val drained = (packed ushr 32) != 0L
            if (written > 0) output.put(outArr, 0, written)
            return drained
        }
    }

    fun destroyDacConverter(handle: Long) {
        if (handle != 0L) dacDestroy(handle)
    }

    // ── DSD Filter Taps ──────────────────────────────────────────────────────

    fun computeDsdFilterCoefficients(bitRate: Int): DoubleArray {
        requireLoaded()
        return dsdFilterCoefficients(bitRate)
            ?: error("DSD filter coefficient design failed for bitRate=$bitRate")
    }

    // ── VersionAudioAligner ──────────────────────────────────────────────────

    fun computeEnergyEnvelope(
        samples: FloatArray,
        sampleRate: Double,
        hopMs: Double,
        winMs: Double,
    ): FloatArray {
        requireLoaded()
        if (samples.isEmpty()) return FloatArray(0)
        return alignComputeEnergyEnvelope(samples, sampleRate, hopMs, winMs) ?: FloatArray(0)
    }

    fun crossCorrelateEnvelopes(
        sourceEnv: FloatArray,
        targetEnv: FloatArray,
        hopMs: Double,
        maxLagSec: Double,
    ): DoubleArray {
        requireLoaded()
        if (sourceEnv.isEmpty() || targetEnv.isEmpty()) return doubleArrayOf(0.0, 0.0, 0.0, 0.0)
        return alignCrossCorrelate(sourceEnv, targetEnv, hopMs, maxLagSec)
            ?: doubleArrayOf(0.0, 0.0, 0.0, 0.0)
    }

    // ── MixWaveform ──────────────────────────────────────────────────────────

    fun createWaveform(fromSeconds: Double, toSeconds: Double, bins: Int): Long {
        requireLoaded()
        return waveformCreate(fromSeconds, toSeconds, bins)
    }

    fun pushWaveformChunk(handle: Long, samples: FloatArray, atSeconds: Double, sampleRate: Int) {
        if (handle == 0L || samples.isEmpty() || sampleRate <= 0) return
        waveformPushChunk(handle, samples, atSeconds, sampleRate)
    }

    fun finishWaveform(handle: Long): FloatArray {
        if (handle == 0L) return FloatArray(0)
        return waveformFinish(handle) ?: FloatArray(0)
    }

    fun destroyWaveform(handle: Long) {
        if (handle != 0L) waveformDestroy(handle)
    }

    // ── BitPerfectPcm zero-copy JNI ──────────────────────────────────────────

    /**
     * Converts whole frames from [input] into little-endian integer PCM ([outputBits]) in [output].
     * Advances both buffers by converted bytes. Returns `true` if every sample converted losslessly.
     */
    fun bitPerfectConvert(
        input: ByteBuffer,
        encodingId: Int,
        inChannels: Int,
        outputBits: Int,
        output: ByteBuffer,
        outChannels: Int,
        inBytesPerSample: Int,
    ): Boolean {
        require(!output.isReadOnly) { "Output buffer is read-only" }
        requireLoaded()
        val inLen = input.remaining()
        val outLen = output.remaining()
        if (inLen == 0 || outLen == 0) return true
        val packed = when {
            input.isDirect && output.isDirect -> bitPerfectConvertDirect(
                input, input.position(), inLen,
                encodingId, inChannels, outputBits,
                output, output.position(), outLen, outChannels,
            )
            input.hasArray() && output.hasArray() && !output.isReadOnly -> bitPerfectConvertBytes(
                input.array(), input.arrayOffset() + input.position(), inLen,
                encodingId, inChannels, outputBits,
                output.array(), output.arrayOffset() + output.position(), outLen, outChannels,
            )
            else -> {
                val inArr = ByteArray(inLen)
                val inDup = input.duplicate()
                inDup.get(inArr)
                val outArr = ByteArray(outLen)
                val res = bitPerfectConvertBytes(
                    inArr, 0, inLen,
                    encodingId, inChannels, outputBits,
                    outArr, 0, outLen, outChannels,
                )
                if (res >= 0L) {
                    val frames = (res ushr 1).toInt()
                    val written = frames * (outputBits / 8) * outChannels
                    if (written > 0) output.put(outArr, 0, written)
                    input.position(input.position() + frames * inBytesPerSample * inChannels)
                }
                return handleConvertPackedResult(res, advanceDone = true)
            }
        }
        require(packed >= 0L) { "BitPerfectPcm native convert rejected arguments (encoding=$encodingId, bits=$outputBits)" }
        val frames = (packed ushr 1).toInt()
        input.position(input.position() + frames * inBytesPerSample * inChannels)
        output.position(output.position() + frames * (outputBits / 8) * outChannels)
        return (packed and 1L) != 0L
    }

    /**
     * Converts whole frames from [input] into little-endian IEEE-754 float32 PCM in [output].
     * Advances both buffers by converted bytes. Returns `true` if conversion is bit-exact.
     */
    fun bitPerfectConvertToFloat(
        input: ByteBuffer,
        encodingId: Int,
        inChannels: Int,
        output: ByteBuffer,
        outChannels: Int,
        inBytesPerSample: Int,
    ): Boolean {
        require(!output.isReadOnly) { "Output buffer is read-only" }
        requireLoaded()
        val inLen = input.remaining()
        val outLen = output.remaining()
        if (inLen == 0 || outLen == 0) return true
        val packed = when {
            input.isDirect && output.isDirect -> bitPerfectConvertToFloatDirect(
                input, input.position(), inLen,
                encodingId, inChannels,
                output, output.position(), outLen, outChannels,
            )
            input.hasArray() && output.hasArray() && !output.isReadOnly -> bitPerfectConvertToFloatBytes(
                input.array(), input.arrayOffset() + input.position(), inLen,
                encodingId, inChannels,
                output.array(), output.arrayOffset() + output.position(), outLen, outChannels,
            )
            else -> {
                val inArr = ByteArray(inLen)
                val inDup = input.duplicate()
                inDup.get(inArr)
                val outArr = ByteArray(outLen)
                val res = bitPerfectConvertToFloatBytes(
                    inArr, 0, inLen,
                    encodingId, inChannels,
                    outArr, 0, outLen, outChannels,
                )
                if (res >= 0L) {
                    val frames = (res ushr 1).toInt()
                    val written = frames * 4 * outChannels
                    if (written > 0) output.put(outArr, 0, written)
                    input.position(input.position() + frames * inBytesPerSample * inChannels)
                }
                return handleConvertPackedResult(res, advanceDone = true)
            }
        }
        require(packed >= 0L) { "BitPerfectPcm native convertToFloat rejected arguments (encoding=$encodingId)" }
        val frames = (packed ushr 1).toInt()
        input.position(input.position() + frames * inBytesPerSample * inChannels)
        output.position(output.position() + frames * 4 * outChannels)
        return (packed and 1L) != 0L
    }

    private fun handleConvertPackedResult(packed: Long, @Suppress("UNUSED_PARAMETER") advanceDone: Boolean): Boolean {
        require(packed >= 0L) { "BitPerfectPcm native conversion rejected arguments" }
        return (packed and 1L) != 0L
    }

    fun bitPerfectApplyFloatGain(
        input: ByteBuffer,
        inputStart: Int,
        output: ByteBuffer,
        outputStart: Int,
        bytes: Int,
        gain: Double,
    ) {
        if (bytes <= 0) return
        require(!output.isReadOnly) { "Output buffer is read-only" }
        requireLoaded()
        require(inputStart >= 0 && outputStart >= 0 && inputStart + bytes <= input.capacity() && outputStart + bytes <= output.capacity()) {
            "Float gain bounds out of range"
        }
        val ok = when {
            input.isDirect && output.isDirect ->
                bitPerfectApplyFloatGainDirect(input, inputStart, output, outputStart, bytes, gain)
            input.hasArray() && output.hasArray() ->
                bitPerfectApplyFloatGainBytes(
                    input.array(), input.arrayOffset() + inputStart,
                    output.array(), output.arrayOffset() + outputStart,
                    bytes, gain,
                )
            else -> {
                val buf = ByteArray(bytes)
                val inDup = input.duplicate()
                inDup.position(inputStart)
                inDup.get(buf)
                val applied = bitPerfectApplyFloatGainBytes(buf, 0, buf, 0, bytes, gain)
                if (applied) {
                    val outDup = output.duplicate()
                    outDup.position(outputStart)
                    outDup.put(buf)
                }
                applied
            }
        }
        check(ok) { "BitPerfectPcm native float gain failed (bytes=$bytes, gain=$gain)" }
    }

    fun bitPerfectApplyIntGain(
        input: ByteBuffer,
        inputStart: Int,
        output: ByteBuffer,
        outputStart: Int,
        bytes: Int,
        outputBits: Int,
        validBits: Int,
        gain: Double,
    ) {
        if (bytes <= 0) return
        require(!output.isReadOnly) { "Output buffer is read-only" }
        requireLoaded()
        require(inputStart >= 0 && outputStart >= 0 && inputStart + bytes <= input.capacity() && outputStart + bytes <= output.capacity()) {
            "Int gain bounds out of range"
        }
        val ok = when {
            input.isDirect && output.isDirect ->
                bitPerfectApplyIntGainDirect(input, inputStart, output, outputStart, bytes, outputBits, validBits, gain)
            input.hasArray() && output.hasArray() ->
                bitPerfectApplyIntGainBytes(
                    input.array(), input.arrayOffset() + inputStart,
                    output.array(), output.arrayOffset() + outputStart,
                    bytes, outputBits, validBits, gain,
                )
            else -> {
                val buf = ByteArray(bytes)
                val inDup = input.duplicate()
                inDup.position(inputStart)
                inDup.get(buf)
                val applied = bitPerfectApplyIntGainBytes(buf, 0, buf, 0, bytes, outputBits, validBits, gain)
                if (applied) {
                    val outDup = output.duplicate()
                    outDup.position(outputStart)
                    outDup.put(buf)
                }
                applied
            }
        }
        check(ok) { "BitPerfectPcm native int gain failed (bits=$outputBits, valid=$validBits, gain=$gain)" }
    }

    // ── Private JNI declarations ─────────────────────────────────────────────

    @JvmStatic private external fun spatialCreate(): Long
    @JvmStatic private external fun spatialConfigure(handle: Long, sampleRate: Int, channelCount: Int)
    @JvmStatic private external fun spatialFlush(handle: Long)
    @JvmStatic private external fun spatialReset(handle: Long)
    @JvmStatic private external fun spatialProcessFloat(
        handle: Long,
        enabled: Boolean,
        samples: FloatArray,
        frameCount: Int,
        channelCount: Int,
    ): Boolean
    @JvmStatic private external fun spatialProcessPcm16Direct(
        handle: Long,
        enabled: Boolean,
        input: ByteBuffer,
        inPos: Int,
        output: ByteBuffer,
        outPos: Int,
        frameCount: Int,
    )
    @JvmStatic private external fun spatialProcessPcm16Bytes(
        handle: Long,
        enabled: Boolean,
        input: ByteArray,
        inOff: Int,
        output: ByteArray,
        outOff: Int,
        frameCount: Int,
    )
    @JvmStatic private external fun spatialDestroy(handle: Long)

    @JvmStatic private external fun eqCreate(): Long
    @JvmStatic private external fun eqSetTarget(
        handle: Long,
        enabled: Boolean,
        gainsDb: FloatArray?,
        qs: FloatArray?,
        kinds: IntArray?,
        freqsHz: FloatArray?,
        preampDb: Float,
        balance: Float,
    )
    @JvmStatic private external fun eqConfigure(handle: Long, sampleRate: Int, channelCount: Int)
    @JvmStatic private external fun eqFlush(handle: Long)
    @JvmStatic private external fun eqReset(handle: Long)
    @JvmStatic private external fun eqProcessFloat(
        handle: Long,
        samples: FloatArray,
        frameCount: Int,
        channelCount: Int,
    ): Boolean
    @JvmStatic private external fun eqProcessPcm16Direct(
        handle: Long,
        input: ByteBuffer,
        inPos: Int,
        output: ByteBuffer,
        outPos: Int,
        frameCount: Int,
        channelCount: Int,
        limiterEnabled: Boolean,
    )
    @JvmStatic private external fun eqProcessPcm16Bytes(
        handle: Long,
        input: ByteArray,
        inOff: Int,
        output: ByteArray,
        outOff: Int,
        frameCount: Int,
        channelCount: Int,
        limiterEnabled: Boolean,
    )
    @JvmStatic private external fun eqDestroy(handle: Long)

    @JvmStatic private external fun floatBufAlloc(len: Int): Long
    @JvmStatic private external fun floatBufDestroy(handle: Long)

    @JvmStatic private external fun transitionCreate(): Long
    @JvmStatic private external fun transitionSetCutoffs(handle: Long, lowPassHz: Float, highPassHz: Float)
    @JvmStatic private external fun transitionSyncEcho(
        handle: Long,
        engaged: Boolean,
        delaySeconds: Float,
        send: Float,
        dry: Float,
        generation: Long,
        pendingRingHandle: Long,
    ): Long
    @JvmStatic private external fun transitionConfigure(handle: Long, sampleRate: Int, channelCount: Int)
    @JvmStatic private external fun transitionFlush(handle: Long)
    @JvmStatic private external fun transitionReset(handle: Long)
    @JvmStatic private external fun transitionProcessFloat(
        handle: Long,
        samples: FloatArray,
        frameCount: Int,
        channelCount: Int,
    ): Int
    @JvmStatic private external fun transitionProcessPcm16Direct(
        handle: Long,
        input: ByteBuffer,
        inPos: Int,
        output: ByteBuffer,
        outPos: Int,
        frameCount: Int,
        channelCount: Int,
    )
    @JvmStatic private external fun transitionProcessPcm16Bytes(
        handle: Long,
        input: ByteArray,
        inOff: Int,
        output: ByteArray,
        outOff: Int,
        frameCount: Int,
        channelCount: Int,
    )
    @JvmStatic private external fun transitionDestroy(handle: Long)

    @JvmStatic private external fun loudnessCreate(): Long
    @JvmStatic private external fun loudnessOnStreamBoundary(handle: Long)
    @JvmStatic private external fun loudnessConfigure(handle: Long, sampleRate: Int, channelCount: Int)
    @JvmStatic private external fun loudnessFlush(handle: Long)
    @JvmStatic private external fun loudnessReset(handle: Long)
    @JvmStatic private external fun loudnessProcessFloat(
        handle: Long,
        samples: FloatArray,
        frameCount: Int,
        channelCount: Int,
        targetGain: Float,
        targetTrim: Float,
        holdLimiter: Boolean,
        snapOverride: Boolean,
    ): Boolean
    @JvmStatic private external fun loudnessDestroy(handle: Long)

    @JvmStatic private external fun dspChainProcessFloat(
        spatialHandle: Long,
        spatialEnabled: Boolean,
        eqHandle: Long,
        eqLimiterEnabled: Boolean,
        transitionHandle: Long,
        loudnessHandle: Long,
        loudnessTargetGain: Float,
        loudnessBlendTrim: Float,
        loudnessSnap: Boolean,
        samples: FloatArray,
        frameCount: Int,
        channelCount: Int,
    ): Int

    @JvmStatic private external fun spectrumCreate(): Long
    @JvmStatic private external fun spectrumObserve(
        handle: Long,
        samples: FloatArray,
        channelCount: Int,
        frames: Int,
        sampleRate: Int,
        timeUs: Long,
    )
    @JvmStatic private external fun spectrumHeardAt(handle: Long, streamUs: Long, nowNs: Long)
    @JvmStatic private external fun spectrumClear(handle: Long)
    @JvmStatic private external fun spectrumRead(handle: Long, out: FloatArray, nowNs: Long): Boolean
    @JvmStatic private external fun spectrumReadBass(handle: Long, nowNs: Long): Float
    @JvmStatic private external fun spectrumReadMean(handle: Long, from: Int, to: Int, nowNs: Long): Float
    @JvmStatic private external fun spectrumDestroy(handle: Long)

    @JvmStatic private external fun dacCanResample(inputRate: Int, outputRate: Int): Boolean
    @JvmStatic private external fun dacCreate(
        encodingId: Int,
        channels: Int,
        inputRate: Int,
        outputRate: Int,
        validBits: Int,
        containerBits: Int,
        outputChannels: Int,
        wireIsFloat: Boolean,
    ): Long
    @JvmStatic private external fun dacReset(handle: Long)
    @JvmStatic private external fun dacProcessDirect(
        handle: Long,
        input: ByteBuffer,
        inPos: Int,
        inLen: Int,
        output: ByteBuffer,
        outPos: Int,
        outLen: Int,
    ): Long
    @JvmStatic private external fun dacProcessBytes(
        handle: Long,
        input: ByteArray,
        inOff: Int,
        inLen: Int,
        output: ByteArray,
        outOff: Int,
        outLen: Int,
    ): Long
    @JvmStatic private external fun dacDrainDirect(
        handle: Long,
        output: ByteBuffer,
        outPos: Int,
        outLen: Int,
    ): Long
    @JvmStatic private external fun dacDrainBytes(
        handle: Long,
        output: ByteArray,
        outOff: Int,
        outLen: Int,
    ): Long
    @JvmStatic private external fun dacDestroy(handle: Long)

    @JvmStatic private external fun dsdFilterCoefficients(bitRate: Int): DoubleArray?

    @JvmStatic private external fun alignComputeEnergyEnvelope(
        samples: FloatArray,
        sampleRate: Double,
        hopMs: Double,
        winMs: Double,
    ): FloatArray?
    @JvmStatic private external fun alignCrossCorrelate(
        sourceEnv: FloatArray,
        targetEnv: FloatArray,
        hopMs: Double,
        maxLagSec: Double,
    ): DoubleArray?

    @JvmStatic private external fun waveformCreate(fromSeconds: Double, toSeconds: Double, bins: Int): Long
    @JvmStatic private external fun waveformPushChunk(
        handle: Long,
        samples: FloatArray,
        atSeconds: Double,
        sampleRate: Int,
    )
    @JvmStatic private external fun waveformFinish(handle: Long): FloatArray?
    @JvmStatic private external fun waveformDestroy(handle: Long)

    @JvmStatic private external fun bitPerfectConvertDirect(
        input: ByteBuffer,
        inPos: Int,
        inLen: Int,
        encodingId: Int,
        inChannels: Int,
        outputBits: Int,
        output: ByteBuffer,
        outPos: Int,
        outLen: Int,
        outChannels: Int,
    ): Long
    @JvmStatic private external fun bitPerfectConvertBytes(
        input: ByteArray,
        inOff: Int,
        inLen: Int,
        encodingId: Int,
        inChannels: Int,
        outputBits: Int,
        output: ByteArray,
        outOff: Int,
        outLen: Int,
        outChannels: Int,
    ): Long
    @JvmStatic private external fun bitPerfectConvertToFloatDirect(
        input: ByteBuffer,
        inPos: Int,
        inLen: Int,
        encodingId: Int,
        inChannels: Int,
        output: ByteBuffer,
        outPos: Int,
        outLen: Int,
        outChannels: Int,
    ): Long
    @JvmStatic private external fun bitPerfectConvertToFloatBytes(
        input: ByteArray,
        inOff: Int,
        inLen: Int,
        encodingId: Int,
        inChannels: Int,
        output: ByteArray,
        outOff: Int,
        outLen: Int,
        outChannels: Int,
    ): Long
    @JvmStatic private external fun bitPerfectApplyFloatGainDirect(
        input: ByteBuffer,
        inPos: Int,
        output: ByteBuffer,
        outPos: Int,
        bytes: Int,
        gain: Double,
    ): Boolean
    @JvmStatic private external fun bitPerfectApplyFloatGainBytes(
        input: ByteArray,
        inOff: Int,
        output: ByteArray,
        outOff: Int,
        bytes: Int,
        gain: Double,
    ): Boolean
    @JvmStatic private external fun bitPerfectApplyIntGainDirect(
        input: ByteBuffer,
        inPos: Int,
        output: ByteBuffer,
        outPos: Int,
        bytes: Int,
        outputBits: Int,
        validBits: Int,
        gain: Double,
    ): Boolean
    @JvmStatic private external fun bitPerfectApplyIntGainBytes(
        input: ByteArray,
        inOff: Int,
        output: ByteArray,
        outOff: Int,
        bytes: Int,
        outputBits: Int,
        validBits: Int,
        gain: Double,
    ): Boolean
}
