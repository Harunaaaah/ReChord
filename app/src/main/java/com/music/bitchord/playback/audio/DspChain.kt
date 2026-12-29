package com.music.bitchord.playback.audio

import android.util.Log
import com.music.bitchord.BuildConfig
import com.music.bitchord.playback.EqualizerProcessor
import com.music.bitchord.playback.LoudnessProcessor
import com.music.bitchord.playback.SpatialAudioProcessor
import com.music.bitchord.playback.TransitionFilterProcessor
import com.music.bitchord.rust.ReChordDspNative

/**
 * Composite DSP chain executing ReChord's audio processors in their canonical sequence inside
 * a single fused Rust JNI pass (`Spatial -> Equalizer -> Transition(+Echo) -> Loudness`):
 *
 * When every stage is idle/bypassed, returns immediately with 0 JNI calls and 0 samples touched,
 * preserving bit-exact 16/24-bit round-trip identity.
 */
class DspChain(
    val spatial: SpatialAudioProcessor = SpatialAudioProcessor(),
    val equalizer: EqualizerProcessor = EqualizerProcessor(),
    val transition: TransitionFilterProcessor = TransitionFilterProcessor(),
    val loudness: LoudnessProcessor = LoudnessProcessor(),
) : FloatAudioProcessor {

    private var currentSampleRate: Int = 0
    private var processCounter: Long = 0L

    override fun configure(sampleRate: Int, channelCount: Int) {
        this.currentSampleRate = sampleRate
        spatial.configure(sampleRate, channelCount)
        equalizer.configure(sampleRate, channelCount)
        transition.configure(sampleRate, channelCount)
        loudness.configure(sampleRate, channelCount)
    }

    /** A new track has begun gaplessly on this sink; see [LoudnessProcessor.onStreamBoundary]. */
    fun onStreamBoundary() {
        loudness.onStreamBoundary()
    }

    override fun process(block: AudioBlock) {
        if (block.frameCount == 0) return

        if (BuildConfig.DEBUG) {
            processCounter++
            if (processCounter == 1L || processCounter % 500L == 0L) {
                try {
                    val count = processCounter
                    val frames = block.frameCount
                    val sr = currentSampleRate
                    val spatialOn = spatial.enabled
                    val eqOn = equalizer.isEnabled
                    val transitionOn = transition.isFiltering
                    Log.d(
                        TAG,
                        "process() #$count frames=$frames sr=$sr " +
                            "spatial=$spatialOn eq=$eqOn transition=$transitionOn",
                    )
                } catch (_: Throwable) {
                }
            }
        }

        val targetGain = loudness.resolveTargetGain()
        val spatialOn = spatial.enabled
        val eqNeeds = equalizer.needsRun()
        val transNeeds = transition.needsRun()
        val loudNeeds = loudness.needsRun(targetGain)

        if (!spatialOn && !eqNeeds && !transNeeds && !loudNeeds) {
            loudness.consumePendingSnap()
            loudness.holdLimiter = false
            return
        }

        equalizer.syncTargetOnAudioThread()
        transition.syncParamsOnAudioThread()

        val flags = ReChordDspNative.processDspChainFloat(
            spatialHandle = spatial.nativeHandle(),
            spatialEnabled = spatialOn,
            eqHandle = equalizer.nativeHandle(),
            eqLimiterEnabled = equalizer.limiterEnabled,
            transitionHandle = transition.nativeHandle(),
            loudnessHandle = loudness.nativeHandle(),
            loudnessTargetGain = targetGain,
            loudnessBlendTrim = loudness.blendTrimTarget(),
            loudnessSnap = loudness.consumePendingSnap(),
            samples = block.samples,
            frameCount = block.frameCount,
            channelCount = block.channelCount,
        )

        val eqShaping = (flags and ReChordDspNative.CHAIN_FLAG_EQ_SHAPING) != 0
        val filtering = (flags and ReChordDspNative.CHAIN_FLAG_TRANSITION_FILTERING) != 0
        val echoing = (flags and ReChordDspNative.CHAIN_FLAG_TRANSITION_ECHOING) != 0
        val touched = (flags and ReChordDspNative.CHAIN_FLAG_TOUCHED) != 0

        equalizer.updateShapingFromChain(eqShaping)
        transition.updateFlagsFromChain(flags)
        loudness.holdLimiter = dspNeedsLimiter(
            equalizerShaping = eqShaping && equalizer.limiterEnabled,
            spatialEnabled = spatialOn,
            transitionFiltering = filtering,
            echoEngaged = echoing,
        )
        loudness.updateActive(touched)
    }

    @Suppress("DEPRECATION")
    override fun flush() {
        spatial.flush()
        equalizer.flush()
        transition.flush()
        loudness.flush()
    }

    override fun reset() {
        processCounter = 0L
        spatial.reset()
        equalizer.reset()
        transition.reset()
        loudness.reset()
    }

    /** Frees all four native DSP handles deterministically when the sink is permanently released. */
    fun release() {
        spatial.release()
        equalizer.release()
        transition.release()
        loudness.release()
    }

    companion object {
        private const val TAG = "DspChain"
    }
}

/** Whether any stage can lift the mix past full scale and needs the limiter. */
internal fun dspNeedsLimiter(
    equalizerShaping: Boolean,
    spatialEnabled: Boolean,
    transitionFiltering: Boolean,
    echoEngaged: Boolean,
): Boolean = equalizerShaping || spatialEnabled || transitionFiltering || echoEngaged
