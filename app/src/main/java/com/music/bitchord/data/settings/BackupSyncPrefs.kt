package com.music.bitchord.data.settings

import com.music.bitchord.data.jellyfin.updateFromUrl
import com.music.bitchord.data.subsonic.updateFromUrl as updateSubsonicFromUrl
import com.music.bitchord.data.webdav.update
import com.music.bitchord.ui.components.VideoThumbnails
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import androidx.media3.common.Player
import com.music.bitchord.BuildConfig
import com.music.bitchord.auth.AuthStore
import com.music.bitchord.data.local.FavoriteLocalArtist
import com.music.bitchord.data.SecureDns
import com.music.bitchord.data.SecureDnsMode
import com.music.bitchord.data.local.parseFavoriteLocalArtists
import com.music.bitchord.data.local.serializeFavoriteLocalArtists
import com.music.bitchord.data.local.toggleFavoriteLocalArtistList
import com.music.bitchord.data.scrobbling.ScrobbleRetry
import com.music.bitchord.data.canvas.SpotifyToken
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.data.lyrics.LyricsSource
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.download.DownloadPathTemplate
import com.music.bitchord.playback.AutoMixVisualFeed
import com.music.bitchord.playback.EqLayout
import com.music.bitchord.playback.EqualizerPreset
import com.music.bitchord.ui.player.automix.AutoMixArtworkPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File


/**
 * Credentials ([SECRETS]) live in [authStore]'s encrypted file, not this
 * one: this file is in Android's Auto Backup, so a scrobbler session key or
 * the Spotify cookie kept here was copied to the cloud in plain text and
 * came back on any phone restored from it.
 *
 * Older versions kept them here, so they are moved once — and also after an
 * Auto Backup restore from such a version, which writes them back. A value
 * already in the encrypted store wins: it is the one written since.
 */
internal fun AppSettings.moveSecretsOutOfSettings() {
    val stale = SECRETS.filter { prefs.contains(it) }
    if (stale.isEmpty()) return
    stale.forEach { key ->
        val value = prefs.getString(key, null)
        if (!value.isNullOrEmpty() && !authStore.hasSettingSecret(key)) {
            authStore.setSettingSecret(key, value)
        }
    }
    prefs.edit().apply { stale.forEach { remove(it) } }.apply()
}

/**
 * Track the active network so [effectiveAudioQuality] can answer without
 * touching ConnectivityManager. Stream resolution happens off the main
 * thread mid-playback; a callback keeps that lookup off the hot path and
 * lets the settings page show which ceiling is currently in force.
 */
internal fun AppSettings.watchConnection(context: Context) {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
    val refresh = {
        meteredConnection.value = runCatching {
            if (manager.activeNetwork == null) null else manager.isActiveNetworkMetered
        }.getOrNull()
    }
    refresh()
    runCatching {
        manager.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = refresh()
                override fun onLost(network: Network) = refresh()
                override fun onCapabilitiesChanged(
                    network: Network,
                    capabilities: NetworkCapabilities,
                ) = refresh()
            },
        )
    }
}

internal fun AppSettings.migrateLegacyLocalMusicConfig(context: Context) {
    val legacyUri = prefs.getString(KEY_LOCAL_MUSIC_FOLDER_URI, "").orEmpty()
    val editor = prefs.edit()
    when {
        legacyUri.isNotBlank() -> {
            val label = com.music.bitchord.data.local.LocalMediaRepository.selectedFolderLabel(legacyUri) ?: legacyUri
            val migrated = listOf(
                LocalScanFolder(
                    id = legacyUri,
                    isTreeUri = true,
                    label = label,
                    includeSubfolders = true,
                ),
            )
            editor.putString(KEY_LOCAL_MUSIC_SCAN_MODE, LocalMusicScanMode.SPECIFIC_FOLDERS.name)
            editor.putString(
                KEY_LOCAL_MUSIC_FOLDERS,
                localFoldersJson.encodeToString(ListSerializer(LocalScanFolder.serializer()), migrated),
            )
        }
        File(context.filesDir, "local-music-index-v1.json").exists() ||
            File(context.filesDir, "local-music-index-v2.json").exists() -> {
            editor.putString(KEY_LOCAL_MUSIC_SCAN_MODE, LocalMusicScanMode.ALL_FOLDERS.name)
        }
        else -> {
            editor.putString(KEY_LOCAL_MUSIC_SCAN_MODE, LocalMusicScanMode.NOT_CONFIGURED.name)
        }
    }
    editor.apply()
}

/**
 * Every stored preference, for an export.
 *
 * Read off the preference file wholesale rather than assembled from the
 * flows above, so a setting added in a later build is in the backup the day
 * it is added instead of the day somebody remembers to list it here. What is
 * *left out* is therefore the part worth stating explicitly, and it is
 * [SECRETS]: an export is a file the user is about to put in Drive or a
 * chat, and a scrobbler session key or an API secret in it is a credential
 * that has left the device in plain text. Signing back in after a restore is
 * a minute; a leaked session key is not recoverable at all.
 *
 * The Discord token is not here for the same reason and one more: it never
 * reaches this file. It lives in the encrypted store — see [AuthStore] — and
 * so does the YouTube cookie, which means neither can be exported by
 * accident.
 */
internal fun AppSettings.exportPrefsImpl(): Map<String, Any?> {
    if (!isPrefsInitialized()) return emptyMap()
    val exported = LinkedHashMap<String, Any?>()
    exported.putAll(prefs.all.filterKeys { it !in SECRETS && it !in DEVICE_LOCAL })
    exported.putAll(SearchHistory.exportForBackup())
    return exported
}

/**
 * Replaces the preference file with [values] and re-reads it.
 *
 * A replace, not a merge: a partial restore leaves a device holding half of
 * one configuration and half of another, which is the one outcome nobody
 * asked for. Keys in [SECRETS] survive untouched — they were never in the
 * file being restored from, and clearing them would sign the user out of
 * services the backup has nothing to say about.
 */
internal fun AppSettings.importPrefsImpl(values: Map<String, Any?>) {
    if (!isPrefsInitialized()) return
    val existing = prefs.all
    val kept = existing.filterKeys { it in SECRETS || it in DEVICE_LOCAL }
    val merged = LinkedHashMap<String, Any?>()
    merged.putAll(kept)
    val incoming = LinkedHashMap<String, Any?>()
    values.forEach { (key, value) ->
        if (key in SECRETS || key in DEVICE_LOCAL) return@forEach
        val prior = existing[key]
        val typeMatches = value != null && (
            prior == null || prior::class == value::class || (prior is Set<*> && value is Set<*>)
        )
        if (typeMatches) {
            incoming[key] = value
            merged[key] = value
        } else if (prior != null) {
            // Keep the existing value if an incoming fork key is malformed or mismatched.
            merged[key] = prior
        }
    }
    fun writeMap(entries: Map<String, Any?>) {
        prefs.edit().apply {
            clear()
            entries.forEach { (key, value) ->
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is String -> putString(key, value)
                    is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                    else -> Unit
                }
            }
        }.apply()
    }
    writeMap(merged)
    try {
        reload()
    } catch (_: ClassCastException) {
        // On a fresh install, another fork may store a known key with a different primitive
        // type. Re-apply incoming keys individually and drop only the colliding ones.
        val safe = LinkedHashMap<String, Any?>(kept)
        writeMap(safe)
        for ((key, value) in incoming) {
            safe[key] = value
            writeMap(safe)
            if (runCatching { reload() }.isFailure) {
                safe.remove(key)
                existing[key]?.let { safe[key] = it }
                writeMap(safe)
            }
        }
        runCatching { reload() }
    }
}
