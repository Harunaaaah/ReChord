package com.music.bitchord.data.playlists

import android.content.Context
import android.util.Log
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.playlist.applyLikedCustomOrder
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.music.bitchord.data.ReChordStoreBridge

/**
 * Durable per-account local custom order for Liked Music (`VLLM`), stored solely
 * in Rust SQLite (`kv_blobs` namespace `liked_order`).
 */
object LikedOrderStore {
    private const val TAG = "LikedOrderStore"
    private const val DIR_NAME = "liked_order"
    private const val KV_NAMESPACE = "liked_order"
    private const val SCHEMA = 1

    private val lock = Any()
    // Empty list sentinel means "checked disk, no custom order saved".
    private val memory = ConcurrentHashMap<String, List<String>>()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class StoredLikedOrder(
        val schema: Int = SCHEMA,
        val videoIds: List<String> = emptyList(),
    )

    fun read(context: Context, listener: String): List<String>? {
        memory[listener]?.let { return it.takeIf(List<String>::isNotEmpty) }
        ReChordStoreBridge.awaitMigrationOffMainThread()
        return synchronized(lock) {
            memory[listener]?.let { return@synchronized it.takeIf(List<String>::isNotEmpty) }
            val keyHash = hashKey(listener)
            val store = ReChordStoreBridge.store(context) ?: return@synchronized null

            var storeError = false
            val fromRust = try {
                store.getKvBlob(KV_NAMESPACE, keyHash)
            } catch (t: Throwable) {
                storeError = true
                Log.w(TAG, "Failed to read liked order from SQLite", t)
                null
            }
            if (fromRust != null) {
                val parsed = runCatching {
                    val stored = json.decodeFromString<StoredLikedOrder>(fromRust)
                    if (stored.schema == SCHEMA) stored.videoIds.filter(String::isNotBlank) else emptyList()
                }.getOrDefault(emptyList())
                memory[listener] = parsed
                return@synchronized parsed.takeIf(List<String>::isNotEmpty)
            }

            // One-time read-only import if a legacy JSON file exists prior to migration settling.
            // Never overwrite SQLite on a transient read error (`!storeError`).
            val legacyFile = legacyFileFor(context, listener)
            if (!storeError && legacyFile.isFile) {
                val imported = runCatching {
                    val raw = legacyFile.readText(Charsets.UTF_8)
                    val stored = json.decodeFromString<StoredLikedOrder>(raw)
                    val keys = if (stored.schema == SCHEMA) stored.videoIds.filter(String::isNotBlank) else emptyList()
                    if (keys.isNotEmpty()) {
                        if (runCatching { store.putKvBlob(KV_NAMESPACE, keyHash, SCHEMA, raw) }.isSuccess) {
                            runCatching { legacyFile.renameTo(File("${legacyFile.path}.bak")) }
                        }
                    }
                    keys
                }.onFailure { Log.w(TAG, "Failed to import legacy liked order", it) }.getOrNull()
                if (imported != null) {
                    memory[listener] = imported
                    return@synchronized imported.takeIf(List<String>::isNotEmpty)
                }
            }

            if (!storeError && ReChordStoreBridge.isMigrationSettled()) {
                memory[listener] = emptyList()
            }
            null
        }
    }

    fun hasCustomOrder(context: Context, listener: String): Boolean =
        !read(context, listener).isNullOrEmpty()

    fun save(context: Context, listener: String, videoIds: List<String>): Boolean {
        val cleaned = videoIds.asSequence().filter(String::isNotBlank).distinct().toList()
        return synchronized(lock) {
            if (cleaned.isEmpty()) {
                clearLocked(context, listener)
                return@synchronized true
            }
            val store = ReChordStoreBridge.store(context) ?: return@synchronized false
            val payload = json.encodeToString(StoredLikedOrder(SCHEMA, cleaned))
            val keyHash = hashKey(listener)
            runCatching {
                store.putKvBlob(KV_NAMESPACE, keyHash, SCHEMA, payload)
                val legacy = legacyFileFor(context, listener)
                if (legacy.exists()) runCatching { legacy.delete() }
                memory[listener] = cleaned
                true
            }.onFailure {
                Log.w(TAG, "Failed to save liked order to SQLite", it)
            }.getOrDefault(false)
        }
    }

    fun clear(context: Context, listener: String) {
        synchronized(lock) {
            clearLocked(context, listener)
        }
    }

    fun apply(context: Context, listener: String, songs: List<Song>): List<Song> {
        val custom = read(context, listener) ?: return songs
        return applyLikedCustomOrder(songs, custom)
    }

    private fun clearLocked(context: Context, listener: String) {
        memory[listener] = emptyList()
        runCatching {
            ReChordStoreBridge.store(context)?.deleteKvBlob(KV_NAMESPACE, hashKey(listener))
        }
        val legacy = legacyFileFor(context, listener)
        runCatching { if (legacy.exists()) legacy.delete() }
        runCatching { File("${legacy.path}.bak").delete() }
    }

    private fun hashKey(listener: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(listener.encodeToByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun legacyFileFor(context: Context, listener: String): File =
        File(File(context.filesDir, DIR_NAME), "${hashKey(listener)}.json")
}
