package com.music.bitchord.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.music.bitchord.auth.AuthStore
import com.music.bitchord.data.playlists.PlaylistSnapshotCache

/**
 * Limited, Wi-Fi-only revalidation of recently visited playlists. No audio downloads.
 *
 * Pinned in `com.music.bitchord.data` so existing WorkManager schedules stored in
 * Android's WorkDatabase continue resolving this worker class cleanly across upgrades.
 */
class PlaylistSnapshotWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val auth = AuthStore(applicationContext)
        val account = auth.activeSession?.accountId ?: return Result.success()
        val profile = auth.resolvedActiveProfileId ?: return Result.success()
        val listener = "$account:$profile"
        PlaylistSnapshotCache.recentlyOpened(applicationContext, listener).forEach { browseId ->
            PlaylistSnapshotCache.requestSync(applicationContext, listener, browseId).join()
        }
        return Result.success()
    }
}
