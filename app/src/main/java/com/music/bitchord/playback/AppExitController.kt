package com.music.bitchord.playback

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.music.bitchord.download.DownloadService

/**
 * Coordinates a clean, user-initiated app exit from Settings.
 *
 * Stops active downloads and playback (saving the queue snapshot, releasing any held
 * USB DAC, disconnecting Cast, and removing foreground notifications) before closing
 * the task from Recents without calling `exitProcess(0)`.
 */
internal object AppExitController {

    internal fun exitApp(
        context: Context,
        activity: Activity?,
    ) = runExit(
        stopDownloads = { DownloadService.cancelAllAndStop(context) },
        stopPlayback = { PlaybackService.requestAppExit(context) },
        finishTask = { activity?.finishAndRemoveTask() },
    )

    internal fun runExit(
        stopDownloads: () -> Unit,
        stopPlayback: () -> Unit,
        finishTask: () -> Unit,
    ) {
        runCatching { stopDownloads() }
        runCatching { stopPlayback() }
        runCatching { finishTask() }
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
