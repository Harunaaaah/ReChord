package com.music.bitchord.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppExitControllerTest {

    @Test
    fun runExit_runsDownloadsThenPlaybackThenFinishTaskInOrder() {
        val events = mutableListOf<String>()

        AppExitController.runExit(
            stopDownloads = { events += "downloads" },
            stopPlayback = { events += "playback" },
            finishTask = { events += "finish" },
        )

        assertEquals(listOf("downloads", "playback", "finish"), events)
    }

    @Test
    fun runExit_stillFinishesTaskWhenServiceShutdownThrows() {
        var finished = false

        AppExitController.runExit(
            stopDownloads = { error("download service error") },
            stopPlayback = { error("playback service error") },
            finishTask = { finished = true },
        )

        assertTrue(finished)
    }
}
