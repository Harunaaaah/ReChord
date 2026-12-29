package com.music.bitchord.playback

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.music.bitchord.playback.audio.AudioBlock
import com.music.bitchord.playback.audio.DspChain
import com.music.bitchord.playback.audio.HeardSpectrum
import com.music.bitchord.playback.audio.bitperfect.DacFormatConverter
import com.music.bitchord.playback.dsd.DsdBlockDecoder
import com.music.bitchord.playback.dsd.DsdContainer
import com.music.bitchord.playback.dsd.DsdFilter
import com.music.bitchord.playback.dsd.DsdFormat
import com.music.bitchord.playback.dsd.DsdRawBlock
import com.music.bitchord.playback.smart.MelSpectrogram
import com.music.bitchord.playback.smart.NativeAnalysisLibrary
import com.music.bitchord.playback.smart.TrackFeatures
import com.music.bitchord.playback.smart.VersionAudioAligner
import com.music.bitchord.playback.smart.VocalSpectrogram
import com.music.bitchord.rust.ReChordDspNative
import com.music.bitchord.rust.ReChordNative
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * End-to-end JVM integration tests proving every `librechord_core` JNI binding (real-time DSP
 * chain, HeardSpectrum, DacFormatConverter, DSD64..DSD1024 decimator, whole-track analysis,
 * Beat This! mel spectrogram, open-unmix vocal STFT, VersionAudioAligner, and MixWaveform)
 * resolves and executes cleanly through Rust with zero C++/Kotlin fallbacks.
 */
@UnstableApi
class RustDspIntegrationTest {

    @Test
    fun nativeAnalysisLibraryPointsToRechordCoreAndLoads() {
        assertEquals("rechord_core", NativeAnalysisLibrary.LIBRARY_NAME)
        assertTrue(ReChordNative.ensureLoaded())
        assertTrue(NativeAnalysisLibrary.available)
        assertTrue(TrackFeatures.available)
        assertTrue(MelSpectrogram.available)
        assertTrue(VocalSpectrogram.available)
        assertTrue(DsdBlockDecoder.available)
    }

    @Test
    fun realTimeDspChainEnginesAndBitExactBypassWorkThroughRustJni() {
        val chain = DspChain()
        try {
            chain.configure(48_000, 2)
            val block = AudioBlock(channelCount = 2, capacityFrames = 256)
            block.reset(128)
            for (i in 0 until 256) {
                block.samples[i] = sin(2.0 * PI * 440.0 * (i / 2) / 48_000.0).toFloat() * 0.4f
            }
            val snapshot = block.samples.copyOf()

            // Idle bypass must be 100% bit-exact
            chain.process(block)
            assertArrayEquals(snapshot, block.samples, 0f)
            assertFalse(chain.equalizer.isShaping)

            // Active spatial + EQ + transition + echo + loudness runs fused Rust pass
            chain.spatial.enabled = true
            val gains = FloatArray(EqLayout.SLOTS).apply { this[6] = 6f }
            val qs = FloatArray(EqLayout.SLOTS) { 1f }
            chain.equalizer.setTuning(true, EqCurve.of(gains, qs), 0f)
            chain.transition.setCutoffs(2_000f, 80f)
            chain.transition.setEcho(0.05f, 0.5f, 0.8f)
            chain.loudness.track("t1", null)
            chain.loudness.gainFor = { 1.2f }
            chain.process(block)
            assertTrue(chain.equalizer.isShaping)
            assertTrue(chain.transition.isFiltering)
            assertTrue(chain.transition.isEchoing)
            assertFalse(snapshot.contentEquals(block.samples))

            // Flush & reset clean without crashing, and verify EQ retains target tuning across reset
            chain.flush()
            chain.reset()
            chain.configure(48_000, 2)
            chain.process(block)
            assertTrue(chain.equalizer.isShaping)
        } finally {
            chain.release()
        }
    }

    @Test
    fun heardSpectrumAndDacConverterAndAlignerWorkThroughRustJni() {
        HeardSpectrum().use { spec ->
            val frames = 2048
            val samples = FloatArray(frames) { i ->
                (sin(2.0 * PI * 1_000.0 * i / 48_000.0) * 0.8).toFloat()
            }
            spec.observe(samples, 1, frames, 48_000, 0L)
            spec.heardAt(25_000L, 1_000_000L)
            val bands = FloatArray(HeardSpectrum.BAND_COUNT)
            assertTrue(spec.read(bands, 1_000_000L))
            assertTrue(bands.max() > 0.5f)
            assertTrue(spec.readBass(1_000_000L) >= 0f)
            assertTrue(spec.readMean(10, 15, 1_000_000L) > 0.1f)
        }

        assertTrue(DacFormatConverter.canResample(96_000, 48_000))
        DacFormatConverter(
            encoding = C.ENCODING_PCM_16BIT,
            channels = 2,
            inputRate = 96_000,
            outputRate = 48_000,
            validBits = 16,
            containerBits = 16,
        ).use { conv ->
            val input = ByteBuffer.allocateDirect(4 * 512).order(ByteOrder.LITTLE_ENDIAN)
            repeat(512) {
                input.putShort(10_000).putShort(10_000)
            }
            input.flip()
            val out = ByteBuffer.allocateDirect(4 * 512).order(ByteOrder.LITTLE_ENDIAN)
            conv.process(input, out)
            assertTrue(conv.drain(out))
            assertEquals(256 * 4, out.position())
        }

        // VersionAudioAligner Rust FFT correlation
        val src = FloatArray(600) { i -> abs(sin(i * 0.17)).toFloat() }
        val tgt = FloatArray(600) { i -> if (i >= 25) src[i - 25] else 0f }
        val corr = VersionAudioAligner.crossCorrelate(src, tgt, hopMs = 10.0, maxLagSec = 2.0)
        assertEquals(25, corr.lagFrames)
        assertTrue(corr.confidence > 0.95)
    }

    @Test
    fun dsdBlockDecoderDecimatesDsd64ThroughRust() {
        for (rate in DsdFormat.supportedBitRates) {
            val fmt = DsdFormat(
                container = DsdContainer.DFF,
                bitRate = rate,
                channels = 1,
                sampleCount = 4096L,
                dataOffset = 0L,
                dataBytes = 512L,
            )
            val coeffs = DsdFilter.coefficients(fmt)
            assertEquals(fmt.filterTaps, coeffs.size)
            assertEquals(1.0, coeffs.sum(), 1e-12)
        }

        val format = DsdFormat(
            container = DsdContainer.DFF,
            bitRate = 2_822_400,
            channels = 2,
            sampleCount = 16_384L,
            dataOffset = 0L,
            dataBytes = 4_096L,
        )
        DsdBlockDecoder(format).use { decoder ->
            val block = DsdRawBlock(
                bytes = ByteArray(4_096) { 0xFF.toByte() },
                size = 4_096,
                firstSample = 0L,
                sampleCount = 16_384L,
            )
            val out = FloatArray(4_096)
            val f1 = decoder.decode(block, out)
            val f2 = decoder.decode(null, out)
            assertEquals(format.pcmFrames.toInt(), f1 + f2)
            assertTrue(decoder.ended)
        }
    }

    @Test
    fun trackFeaturesAnalyzesClickTrackAndResamplesThroughRust() {
        assertEquals(11_025.0, TrackFeatures.sampleRate, 0.01)
        val sr = 11_025.0
        val duration = 12.0
        val n = (sr * duration).toInt()
        val samples = FloatArray(n)
        val beatSamples = (sr * 0.5).toInt() // 120 BPM
        for (beat in 0 until 24) {
            val start = beat * beatSamples
            val end = minOf(n, start + beatSamples)
            for (i in start until end) {
                val t = i / sr
                val k = i - start
                val decay = exp(-k / (sr * 0.03))
                samples[i] = (sin(2.0 * PI * 110.0 * t) * decay * 0.8).toFloat()
            }
        }
        val features = TrackFeatures.analyze(samples, duration)
        assertNotNull(features)
        features!!
        assertTrue("Expected ~120 BPM, got ${features.bpm}", abs(features.bpm - 120.0) < 2.0)
        assertTrue(features.downbeats.isNotEmpty())
        assertTrue(features.energyCurve.isNotEmpty())

        val resampled = TrackFeatures.resample(FloatArray(44_100) { 0.5f }, 44_100.0, 11_025.0)
        assertNotNull(resampled)
        assertEquals(11_025, resampled!!.size)
        assertEquals(0.5f, resampled[5_000], 1e-3f)
    }

    @Test
    fun melAndVocalSpectrogramsComputeValidTensorsThroughRust() {
        assertEquals(128, MelSpectrogram.mels)
        assertEquals(22_050.0, MelSpectrogram.sampleRate, 0.01)
        assertEquals(441, MelSpectrogram.hop)

        val melInput = FloatArray(22_050) { i ->
            sin(2.0 * PI * 440.0 * i / 22_050.0).toFloat()
        }
        val mel = MelSpectrogram.compute(melInput)
        assertNotNull(mel)
        assertEquals(51, mel!!.frames)
        assertEquals(51 * 128, mel.values.size)

        assertEquals(2049, VocalSpectrogram.bins)
        assertEquals(44_100.0, VocalSpectrogram.sampleRate, 0.01)
        assertEquals(1024, VocalSpectrogram.hop)
        assertEquals(4096, VocalSpectrogram.fftSize)

        val left = FloatArray(44_100) { i -> sin(2.0 * PI * 1000.0 * i / 44_100.0).toFloat() }
        val right = FloatArray(44_100)
        val vocal = VocalSpectrogram.compute(left, right)
        assertNotNull(vocal)
        assertEquals(44, vocal!!.frames)
        assertEquals(2 * 2049 * 44, vocal.values.size)
        assertTrue(vocal.values[93 * 44 + 22] > 800f)
        assertTrue(vocal.values[(2049 + 93) * 44 + 22] < 1e-3f)
    }

    @Test
    fun mixWaveformBuilderProducesThreeNormalizedBandsThroughRust() {
        val handle = ReChordDspNative.createWaveform(0.0, 1.0, 16)
        assertTrue(handle != 0L)
        try {
            val sr = 44_100
            val chunk = FloatArray(sr) { i ->
                (sin(2.0 * PI * 80.0 * i / sr) * 0.5 + sin(2.0 * PI * 6000.0 * i / sr) * 0.5).toFloat()
            }
            ReChordDspNative.pushWaveformChunk(handle, chunk, 0.0, sr)
            val flat = ReChordDspNative.finishWaveform(handle)
            assertEquals(48, flat.size)
            assertTrue(flat[8] > 0.8f)
            assertTrue(flat[32 + 8] > 0.4f)
        } finally {
            ReChordDspNative.destroyWaveform(handle)
        }
    }
}
