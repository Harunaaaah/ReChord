package com.music.bitchord.data

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LogPolicyTest {
    private val folder: File = Files.createTempDirectory("policy").toFile()
    private val file = File(folder, "playback-log-0.txt")
    private val later = AppDiagnostics.runLater
    private val offThread = AppDiagnostics.runOffThread

    @Before
    fun setUp() {
        AppDiagnostics.runLater = { task, _ -> task.run() }
        AppDiagnostics.runOffThread = { it.run() }
    }

    @After
    fun tearDown() {
        AppDiagnostics.runLater = later
        AppDiagnostics.runOffThread = offThread
        AppDiagnostics.configureRuns(null)
        AppDiagnostics.resetUsbForTest()
        folder.deleteRecursively()
    }

    private fun build(preview: Boolean) =
        AppDiagnostics.configureRuns(DiagnosticRuns(folder, "build 1"), LogPolicy(savesEverything = preview))

    private fun healthyRun() {
        AppDiagnostics.recordPlayback("play")
        AppDiagnostics.recordMemory("memory fine")
        AppDiagnostics.recordPlayback("DAC held through the pause")
    }

    @Test
    fun aHealthyRunOfTheProductionAppWritesNothing() {
        build(preview = false)
        healthyRun()
        assertFalse(file.exists())
        assertTrue("a report still has the steps", AppDiagnostics.runText().contains("DAC held through the pause"))
    }

    @Test
    fun theProductionAppSavesItsStepsBeforeAndroidMayCloseIt() {
        build(preview = false)
        healthyRun()
        AppDiagnostics.recordPlayback("pause", urgent = true)
        assertTrue(file.readText().contains("DAC held through the pause"))
        AppDiagnostics.recordPlayback("seek")
        assertFalse("an ordinary step waits for the next urgent one", file.readText().contains("seek"))
        AppDiagnostics.recordPlayback("status", urgent = true)
        assertTrue(file.readText().contains("seek"))
    }

    @Test
    fun aFaultSavesTheStepsThatLedUpToIt() {
        build(preview = false)
        healthyRun()
        AppDiagnostics.recordUsb("USB lost frames")
        assertTrue(file.readText().contains("DAC held through the pause"))
        AppDiagnostics.recordPlayback("what came after")
        assertTrue(file.readText().contains("what came after"))
    }

    @Test
    fun anErrorAndAStepThatWentWrongCountAsFaultsToo() {
        build(preview = false)
        AppDiagnostics.recordPlayback("playback error 1001", urgent = true, trouble = true)
        assertTrue(file.exists())
        file.delete()
        build(preview = false)
        AppDiagnostics.record("Output change failed", IllegalStateException())
        assertTrue(file.exists())
    }

    @Test
    fun thePreviewAppSavesEverything() {
        build(preview = true)
        AppDiagnostics.recordPlayback("play")
        assertTrue(file.readText().contains("play"))
    }
}
