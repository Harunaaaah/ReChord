package com.music.bitchord.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.playlist.applyLikedCustomOrder
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Durable per-account local custom order for Liked Music (`VLLM`).
 *
 * YouTube Music's `edit_playlist` API does not allow reordering the server-managed
 * Liked Music auto-playlist. Keeping the user's custom `videoId` order here (in
 * `filesDir`, separate from `cacheDir`) ensures:
 * - Android cache eviction never erases the user's manual Liked Music order.
 * - `PlaylistSnapshotCache`'s `VLLM` snapshot stays in YouTube's natural order so
 *   its sub-second Page-1 head-merge fast path continues to work at full speed.
 * - Resetting to default order is instant and works offline.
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
            val file = fileFor(context, listener)
            val backupFile = backupFileFor(file)
            val store = ReChordStoreBridge.store(context)

            // File-wins-if-present invariant: an existing `.json` is either unmigrated legacy data
            // or a newer fallback write after a prior SQLite error.
            if (file.exists()) {
                val readResult = runCatching {
                    val raw = AtomicFile(file).readFully().decodeToString()
                    val stored = json.decodeFromString<StoredLikedOrder>(raw)
                    val keys = if (stored.schema == SCHEMA) stored.videoIds.filter(String::isNotBlank) else emptyList()
                    if (store != null && keys.isNotEmpty()) {
                        if (runCatching { store.putKvBlob(KV_NAMESPACE, keyHash, SCHEMA, raw) }.isSuccess) {
                            runCatching { file.renameTo(backupFile) }
                        }
                    }
                    keys
                }.onFailure { Log.w(TAG, "Failed to read liked order", it) }
                if (readResult.isSuccess) {
                    val parsed = readResult.getOrDefault(emptyList())
                    memory[listener] = parsed
                    return@synchronized parsed.takeIf(List<String>::isNotEmpty)
                }
            }

            if (store != null) {
                var storeError = false
                val fromRust = try {
                    store.getKvBlob(KV_NAMESPACE, keyHash)
                } catch (t: Throwable) {
                    storeError = true
                    Log.w(TAG, "Failed to read liked order from Rust store", t)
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
                if (!storeError && ReChordStoreBridge.isMigrationSettled()) {
                    memory[listener] = emptyList()
                }
                return@synchronized null
            }

            // SQLite unavailable (M2): fall back to `.json.bak` if migration renamed the file earlier.
            if (backupFile.exists()) {
                val parsed = runCatching {
                    val raw = AtomicFile(backupFile).readFully().decodeToString()
                    val stored = json.decodeFromString<StoredLikedOrder>(raw)
                    if (stored.schema == SCHEMA) stored.videoIds.filter(String::isNotBlank) else emptyList()
                }.onFailure { Log.w(TAG, "Failed to read liked order backup", it) }.getOrNull()
                if (parsed != null) {
                    memory[listener] = parsed
                    return@synchronized parsed.takeIf(List<String>::isNotEmpty)
                }
                return@synchronized null
            }

            if (ReChordStoreBridge.isMigrationSettled()) {
                memory[listener] = emptyList()
            }
            null
        }
    }

    fun hasCustomOrder(context: Context, listener: String): Boolean =
        !read(context, listener).isNullOrEmpty()

    fun save(context: Context, listener: String, videoIds: List<String>) {
        val cleaned = videoIds.asSequence().filter(String::isNotBlank).distinct().toList()
        synchronized(lock) {
            if (cleaned.isEmpty()) {
                clearLocked(context, listener)
                return
            }
            val payload = json.encodeToString(StoredLikedOrder(SCHEMA, cleaned))
            val keyHash = hashKey(listener)
            val file = fileFor(context, listener)
            val store = ReChordStoreBridge.store(context)
            val savedToRust = if (store != null) {
                runCatching {
                    store.putKvBlob(KV_NAMESPACE, keyHash, SCHEMA, payload)
                    if (file.exists()) runCatching { AtomicFile(file).delete() }
                    true
                }.getOrDefault(false)
            } else {
                false
            }
            if (savedToRust) {
                memory[listener] = cleaned
                return
            }
            // Clear stale SQLite row on fallback write so newer file is never shadowed (H2).
            if (store != null) runCatching { store.deleteKvBlob(KV_NAMESPACE, keyHash) }
            file.parentFile?.mkdirs()
            val atomic = AtomicFile(file)
            val stream = atomic.startWrite()
            try {
                stream.write(payload.encodeToByteArray())
                atomic.finishWrite(stream)
                memory[listener] = cleaned
            } catch (t: Throwable) {
                atomic.failWrite(stream)
                Log.w(TAG, "Failed to save liked order", t)
            }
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
        val file = fileFor(context, listener)
        if (file.exists()) {
            runCatching { AtomicFile(file).delete() }
                .onFailure { Log.w(TAG, "Failed to delete liked order", it) }
        }
        val backup = backupFileFor(file)
        if (backup.exists()) {
            runCatching { backup.delete() }
        }
    }

    private fun backupFileFor(file: File): File = File("${file.path}.bak")

    private fun hashKey(listener: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(listener.encodeToByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun fileFor(context: Context, listener: String): File =
        File(File(context.filesDir, DIR_NAME), "${hashKey(listener)}.json")
}
