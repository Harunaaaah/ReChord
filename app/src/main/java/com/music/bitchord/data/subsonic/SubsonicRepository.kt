package com.music.bitchord.data.subsonic

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Subsonic / OpenSubsonic library exposed as [Song] rows, shaped like the
 * on-device, WebDAV, SMB, and Jellyfin libraries so the same Songs / Artists /
 * Albums view can draw it.
 *
 * Errors (offline, timeout, invalid credentials) are never cached.
 */
object SubsonicRepository {

    private val sessionMutex = Mutex()

    fun isConfigured(): Boolean = SubsonicConfig.isConfigured(
        url = AppSettings.subsonicUrl.value,
        username = AppSettings.subsonicUsername.value,
        password = AppSettings.subsonicPassword.value,
    )

    suspend fun getSongs(): List<Song> {
        val url = AppSettings.subsonicUrl.value
        val username = AppSettings.subsonicUsername.value
        val password = AppSettings.subsonicPassword.value
        if (!SubsonicConfig.isConfigured(url, username, password)) return emptyList()
        return SubsonicClient.listAudioSongs(
            baseUrl = url,
            username = username,
            password = password,
        ).getOrThrow()
    }

    suspend fun checkSavedConnection(): Result<Unit> {
        val url = AppSettings.subsonicUrl.value
        val username = AppSettings.subsonicUsername.value
        val password = AppSettings.subsonicPassword.value
        if (!SubsonicConfig.isConfigured(url, username, password)) {
            return Result.failure(IllegalStateException("Not configured"))
        }
        return SubsonicClient.ping(url, username, password).map { Unit }
    }

    suspend fun testConnection(
        url: String,
        username: String,
        password: String,
    ): Result<Unit> = SubsonicClient.ping(url.trim(), username.trim(), password).map { Unit }

    /**
     * Verifies credentials with `ping.view` before persisting them so a typo
     * never overwrites a working server configuration.
     */
    suspend fun signInAndSave(
        url: String,
        username: String,
        password: String,
    ): Result<Unit> = sessionMutex.withLock {
        withContext(Dispatchers.IO) {
            val cleanUrl = SubsonicConfig.normalizeUrl(url)
            val cleanUser = username.trim()
            SubsonicClient.ping(cleanUrl, cleanUser, password)
                .getOrElse { return@withContext Result.failure(it) }
            AppSettings.saveSubsonicSession(
                url = cleanUrl,
                username = cleanUser,
                password = password,
            )
            Result.success(Unit)
        }
    }

    suspend fun disconnect() {
        sessionMutex.withLock {
            AppSettings.clearSubsonic()
        }
    }
}
