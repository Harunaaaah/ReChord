package com.music.bitchord.playback.smart

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies that [TrackAnalyzer] keeps BeatTracker / VocalTracker (and thus ONNX Runtime /
 * `libonnxruntime.so`) strictly lazy-allocated so normal startup, playback, memory trimming,
 * and service teardown never touch ONNX unless AutoMix AI inference actually executes.
 */
class LazyOnnxGateTest {

    @Test
    fun trackAnalyzerLazilyInstantiatesOnnxTrackersWithInitGuards() {
        val candidates = listOf(
            File("src/main/java/com/music/bitchord/playback/smart/TrackAnalyzer.kt"),
            File("app/src/main/java/com/music/bitchord/playback/smart/TrackAnalyzer.kt"),
        )
        val source = candidates.first { it.isFile }.readText()

        assertTrue(
            "TrackAnalyzer must lazily construct BeatTracker via by lazy",
            source.contains("private val tracker: BeatTracker by lazy"),
        )
        assertTrue(
            "TrackAnalyzer must lazily construct VocalTracker via by lazy",
            source.contains("private val vocals: VocalTracker by lazy"),
        )
        assertTrue(
            "loadedModels must guard trackerInitialized before touching tracker",
            source.contains("trackerInitialized.get() && tracker.isLoaded"),
        )
        assertTrue(
            "release/trim paths must guard initialization via releaseBeatTrackerIfInitialized()",
            source.contains("fun releaseBeatTrackerIfInitialized()"),
        )
        assertTrue(
            "release/trim paths must guard initialization via releaseVocalTrackerIfInitialized()",
            source.contains("fun releaseVocalTrackerIfInitialized()"),
        )
    }
}
