package com.music.bitchord.playback.crossfade

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.music.bitchord.playback.audio.AudioBlock
import com.music.bitchord.rust.ReChordDspNative
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Automix 4th-order Butterworth SVF transition filter (low-pass + high-pass) and tape-style
 * feedback echo-out backed by Rust `rechord_dsp::transition::TransitionFilterEngine` via
 * zero-copy JNI (zero Kotlin DSP fallback).
 */
@UnstableApi
class TransitionFilterProcessor : BaseAudioProcessor() {

    private val handle = AtomicLong(ReChordDspNative.createTransition())
    private val pendingEchoRing = AtomicLong(0L)
    private val retiredEchoRing = AtomicLong(0L)
    private val allocatedEchoRingCap = AtomicInteger(0)

    @Volatile private var targetLowPassHz: Float = OPEN_HZ
    @Volatile private var targetHighPassHz: Float = OFF_HZ
    @Volatile private var cutoffGeneration: Long = 0L
    private var appliedCutoffGeneration: Long = -1L

    @Volatile private var engineFiltering: Boolean = false

    private var channelCount = 0
    private var sampleRate = 0

    /** How far ahead of the speaker this filter is running, in media microseconds. */
    @Volatile
    var leadUs: Long = 0L

    /** This sink's side of the Automix loop mix. */
    val loop = com.music.bitchord.playback.loopmix.LoopMixPort()

    @Volatile private var echoEngaged = false
    @Volatile private var echoTargetSend = 0f
    @Volatile private var echoTargetDry = 1f
    @Volatile private var echoSeconds = 0f
    @Volatile private var echoGeneration = 0L
    @Volatile private var echoParamVersion = 0L
    private var appliedEchoParamVersion = -1L

    @Volatile private var echoFormatRate = 0
    @Volatile private var echoFormatChannels = 0

    internal fun nativeHandle(): Long = handle.get()

    internal fun updateFlagsFromChain(flags: Int) {
        engineFiltering = (flags and ReChordDspNative.CHAIN_FLAG_TRANSITION_FILTERING) != 0
    }

    internal fun needsRun(): Boolean =
        cutoffGeneration != appliedCutoffGeneration ||
            echoParamVersion != appliedEchoParamVersion ||
            isFiltering ||
            echoEngaged

    internal fun syncParamsOnAudioThread() {
        val h = handle.get()
        if (h == 0L) return
        val cg = cutoffGeneration
        if (cg != appliedCutoffGeneration) {
            ReChordDspNative.setTransitionCutoffs(h, targetLowPassHz, targetHighPassHz)
            appliedCutoffGeneration = cg
        }
        val ev = echoParamVersion
        if (ev != appliedEchoParamVersion) {
            val ringPtr = pendingEchoRing.getAndSet(0L)
            val oldRing = ReChordDspNative.syncTransitionEcho(
                handle = h,
                engaged = echoEngaged,
                delaySeconds = echoSeconds,
                send = echoTargetSend,
                dry = echoTargetDry,
                generation = echoGeneration,
                pendingRingHandle = ringPtr,
            )
            if (oldRing != 0L) {
                // Defer deallocation off the audio thread.
                val prevRetired = retiredEchoRing.getAndSet(oldRing)
                if (prevRetired != 0L) {
                    ReChordDspNative.destroyFloatBuffer(prevRetired)
                }
            }
            appliedEchoParamVersion = ev
        }
    }

    /** Aims the filter. */
    fun setCutoffs(lowPassHz: Float, highPassHz: Float) {
        targetLowPassHz = lowPassHz.coerceIn(MIN_HZ, OPEN_HZ)
        targetHighPassHz = highPassHz.coerceIn(OFF_HZ, MAX_HIGH_PASS_HZ)
        cutoffGeneration++
    }

    /** Parks both filters. Glided, not snapped. */
    fun open() = setCutoffs(OPEN_HZ, OFF_HZ)

    /** Whether the feedback delay is currently adding wet signal. */
    val isEchoing: Boolean get() = echoEngaged

    val isFiltering: Boolean
        get() = targetLowPassHz < OPEN_HZ || targetHighPassHz > OFF_HZ || engineFiltering

    /**
     * Engages the echo out, or moves it. Pre-allocates the native delay ring here on the
     * controller thread so the audio thread never allocates.
     */
    fun setEcho(delaySeconds: Float, send: Float, dry: Float) {
        reapRetiredRing()
        if (delaySeconds != echoSeconds || !echoEngaged) {
            val frames = (delaySeconds.coerceIn(0f, MAX_ECHO_SECONDS) * echoFormatRate).toInt()
            val needed = frames * echoFormatChannels
            if (needed > allocatedEchoRingCap.get()) {
                val allocated = ReChordDspNative.allocFloatBuffer(needed)
                if (allocated != 0L) {
                    allocatedEchoRingCap.set(needed)
                    val replaced = pendingEchoRing.getAndSet(allocated)
                    if (replaced != 0L) ReChordDspNative.destroyFloatBuffer(replaced)
                }
            }
            echoSeconds = delaySeconds
            echoGeneration++
        }
        echoTargetSend = send.coerceIn(0f, 1f)
        echoTargetDry = dry.coerceIn(0f, 1f)
        echoEngaged = true
        echoParamVersion++
    }

    /** Drops the echo and puts the dry signal back. */
    fun parkEcho() {
        reapRetiredRing()
        echoEngaged = false
        echoTargetSend = 0f
        echoTargetDry = 1f
        echoParamVersion++
    }

    /** Configures the Float32 DSP engine for [sampleRate] and [channelCount]. */
    fun configure(sampleRate: Int, channelCount: Int) {
        this.sampleRate = sampleRate
        this.channelCount = channelCount
        echoFormatRate = sampleRate
        echoFormatChannels = channelCount
        val h = ensureHandle()
        syncParamsOnAudioThread()
        ReChordDspNative.configureTransition(h, sampleRate, channelCount)
        engineFiltering = targetLowPassHz < OPEN_HZ || targetHighPassHz > OFF_HZ
    }

    /** Processes interleaved Float32 audio samples in [block] in-place. */
    fun process(block: AudioBlock) {
        val frameCount = block.frameCount
        if (frameCount == 0 || channelCount < 1 || sampleRate <= 0) return
        if (!needsRun()) return
        val h = handle.get()
        if (h == 0L) return
        syncParamsOnAudioThread()
        val flags = ReChordDspNative.processTransitionFloat(h, block.samples, frameCount, channelCount)
        engineFiltering = (flags and ReChordDspNative.TRANSITION_FLAG_FILTERING) != 0
    }

    /** 16-bit PCM only. */
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount < 1) {
            Log.w(
                TAG,
                "Transition filtering inactive: encoding=${inputAudioFormat.encoding} " +
                    "channels=${inputAudioFormat.channelCount} is not 16-bit PCM",
            )
            return AudioProcessor.AudioFormat.NOT_SET
        }
        configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        return inputAudioFormat
    }

    override fun onFlush() {
        syncParamsOnAudioThread()
        ReChordDspNative.flushTransition(handle.get())
        engineFiltering = targetLowPassHz < OPEN_HZ || targetHighPassHz > OFF_HZ
    }

    override fun onReset() {
        parkEcho()
        reapPendingAndRetiredRings()
        allocatedEchoRingCap.set(0)
        targetLowPassHz = OPEN_HZ
        targetHighPassHz = OFF_HZ
        cutoffGeneration++
        engineFiltering = false
        ReChordDspNative.resetTransition(handle.get())
        appliedCutoffGeneration = cutoffGeneration
        appliedEchoParamVersion = echoParamVersion
        channelCount = 0
        sampleRate = 0
    }

    override fun queueInput(inputBuffer: java.nio.ByteBuffer) {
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
        syncParamsOnAudioThread()
        inputBuffer.order(ByteOrder.nativeOrder())
        outputBuffer.order(ByteOrder.nativeOrder())
        ReChordDspNative.processTransitionPcm16(h, inputBuffer, outputBuffer, frameCount, channelCount)
        outputBuffer.flip()
    }

    fun release() {
        reapPendingAndRetiredRings()
        allocatedEchoRingCap.set(0)
        val h = handle.getAndSet(0L)
        if (h != 0L) ReChordDspNative.destroyTransition(h)
    }

    @Suppress("removal", "DEPRECATION")
    protected fun finalize() {
        release()
    }

    private fun reapRetiredRing() {
        val retired = retiredEchoRing.getAndSet(0L)
        if (retired != 0L) ReChordDspNative.destroyFloatBuffer(retired)
    }

    private fun reapPendingAndRetiredRings() {
        val pending = pendingEchoRing.getAndSet(0L)
        if (pending != 0L) ReChordDspNative.destroyFloatBuffer(pending)
        reapRetiredRing()
    }

    private fun ensureHandle(): Long {
        val existing = handle.get()
        if (existing != 0L) return existing
        val created = ReChordDspNative.createTransition()
        return if (handle.compareAndSet(0L, created)) {
            appliedCutoffGeneration = -1L
            appliedEchoParamVersion = -1L
            created
        } else {
            ReChordDspNative.destroyTransition(created)
            handle.get()
        }
    }

    companion object {
        private const val TAG = "BitChordTransitionFilter"

        /** A low-pass at or above this is doing nothing audible, so it counts as off. */
        const val OPEN_HZ = 20_000f

        /** A high-pass at or below this is doing nothing audible, so it counts as off. */
        const val OFF_HZ = 20f

        /** Nothing musical wants the low end lifted above this. */
        const val MAX_HIGH_PASS_HZ = 2_000f

        private const val MIN_HZ = 10f
        private const val BYTES_PER_SAMPLE = 2
        private const val MAX_ECHO_SECONDS = 1f
    }
}

/**
 * The two filters a transition rides: one over the track arriving, one over the
 * track leaving.
 */
interface TransitionFilters {
    fun incoming(lowPassHz: Float, highPassHz: Float)
    fun outgoing(lowPassHz: Float, highPassHz: Float)
    fun incomingLeadMs(): Long = 0L
    fun outgoingLeadMs(): Long = 0L
    fun incomingEcho(delaySeconds: Float, send: Float, dry: Float) = Unit
    fun outgoingEcho(delaySeconds: Float, send: Float, dry: Float) = Unit
    fun parkEchoes() = Unit

    fun open() {
        incoming(TransitionFilterProcessor.OPEN_HZ, TransitionFilterProcessor.OFF_HZ)
        outgoing(TransitionFilterProcessor.OPEN_HZ, TransitionFilterProcessor.OFF_HZ)
    }

    object None : TransitionFilters {
        override fun incoming(lowPassHz: Float, highPassHz: Float) = Unit
        override fun outgoing(lowPassHz: Float, highPassHz: Float) = Unit
    }
}
