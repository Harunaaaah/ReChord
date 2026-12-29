package com.music.bitchord.data.playlists

import android.content.Context
import android.util.Log
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.LibraryPage
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.ShelfLayout
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UserPlaylist
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import com.music.bitchord.data.ReChordStoreBridge
import com.music.bitchord.data.YtMusicRepository

/**
 * Lightweight per-listener offline cache for [LibraryPage] shelves and song previews.
 * Never caches error states; keeps the user's playlists and library browsable when Wi-Fi
 * or mobile data drops, and refreshes transparently once connectivity returns.
 */
internal object LibrarySnapshotCache {
    private const val TAG = "LibrarySnapshotCache"
    private const val SCHEMA = 1
    private const val DIR_NAME = "library-snapshots"
    private const val KV_NAMESPACE = "library_snapshot"

    private val memory = ConcurrentHashMap<String, LibraryPage>()
    private val writeMutex = Mutex()
    private val clearGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    internal fun trimMemory() {
        memory.clear()
    }

    internal suspend fun read(context: Context, listener: String?): LibraryPage? {
        val key = listener?.takeIf(String::isNotBlank) ?: return null
        memory[key]?.let { return it }
        val gen = clearGeneration.get()
        return withContext(Dispatchers.IO) {
            ReChordStoreBridge.awaitMigrationOffMainThread()
            val snapKey = snapshotKey(key)
            val store = ReChordStoreBridge.store(context) ?: return@withContext null

            var storeError = false
            val fromRust = try {
                store.getKvBlob(KV_NAMESPACE, snapKey)
            } catch (t: Throwable) {
                storeError = true
                Log.w(TAG, "Failed to read cached library snapshot from SQLite: ${t::class.simpleName}")
                null
            }
            if (fromRust != null) {
                val decoded = runCatching { decode(fromRust) }.getOrNull()
                if (decoded != null && !decoded.isEmpty && clearGeneration.get() == gen) {
                    memory[key] = decoded
                    return@withContext decoded
                }
                return@withContext null
            }

            // One-time read-only import if a legacy JSON snapshot exists prior to migration settling.
            val legacyFile = legacySnapshotFile(context, key)
            if (!storeError && legacyFile.isFile) {
                val decoded = runCatching {
                    val raw = legacyFile.readText(Charsets.UTF_8)
                    val page = decode(raw)
                    if (page != null && !page.isEmpty && clearGeneration.get() == gen) {
                        if (runCatching { store.putKvBlob(KV_NAMESPACE, snapKey, SCHEMA, raw) }.isSuccess) {
                            if (clearGeneration.get() != gen) {
                                runCatching { store.deleteKvBlob(KV_NAMESPACE, snapKey) }
                            } else {
                                runCatching { legacyFile.renameTo(File("${legacyFile.path}.bak")) }
                            }
                        }
                    }
                    page
                }.onFailure {
                    Log.w(TAG, "Failed to import legacy library snapshot: ${it::class.simpleName}")
                }.getOrNull()
                if (decoded != null && !decoded.isEmpty && clearGeneration.get() == gen) {
                    memory[key] = decoded
                    return@withContext decoded
                }
            }
            null
        }
    }

    internal suspend fun write(context: Context, listener: String?, page: LibraryPage) {
        val key = listener?.takeIf(String::isNotBlank) ?: return
        if (page.isEmpty) return
        val gen = clearGeneration.get()
        val stripped = page.copy(likedContinuation = null)
        if (clearGeneration.get() == gen) memory[key] = stripped
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                if (clearGeneration.get() != gen) {
                    memory.remove(key, stripped)
                    return@withLock
                }
                val store = ReChordStoreBridge.store(context) ?: return@withLock
                val encoded = encode(stripped)
                val snapKey = snapshotKey(key)
                runCatching {
                    store.putKvBlob(KV_NAMESPACE, snapKey, SCHEMA, encoded)
                    val legacy = legacySnapshotFile(context, key)
                    if (legacy.exists()) runCatching { legacy.delete() }
                    if (clearGeneration.get() != gen) {
                        store.deleteKvBlob(KV_NAMESPACE, snapKey)
                        memory.remove(key, stripped)
                    }
                }.onFailure {
                    // Delete any stale snapshot row and legacy file on write failure so outdated data is never served.
                    runCatching { store.deleteKvBlob(KV_NAMESPACE, snapKey) }
                    runCatching { legacySnapshotFile(context, key).delete() }
                    Log.w(TAG, "Failed to persist cached library snapshot to SQLite: ${it::class.simpleName}")
                }
            }
        }
    }

    internal suspend fun sync(context: Context, listener: String?, page: LibraryPage) {
        if (page.isEmpty) clear(context, listener) else write(context, listener, page)
    }

    internal suspend fun readUserPlaylists(context: Context, listener: String?): List<UserPlaylist> {
        val cachedPage = read(context, listener) ?: return emptyList()
        return cachedPage.shelves
            .firstOrNull { it.title == YtMusicRepository.PLAYLISTS_SHELF }
            ?.items
            ?.mapNotNull { item ->
                val bid = item.browseId?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                UserPlaylist(
                    playlistId = bid.removePrefix("VL"),
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                )
            }
            .orEmpty()
    }

    internal fun reconcileLibraryShelves(
        listener: String?,
        serverShelves: List<HomeShelf>,
        localPlaylists: List<UserPlaylist>,
        existingLibrary: LibraryPage?,
    ): List<HomeShelf> {
        val localPlaylistsById = localPlaylists.associateBy { it.browseId }
        val existingShelfById = existingLibrary?.shelves
            ?.firstOrNull { it.title == YtMusicRepository.PLAYLISTS_SHELF }
            ?.items?.mapNotNull { item -> item.browseId?.let { it to item } }
            ?.toMap().orEmpty()
        val hasPlaylistsShelf = serverShelves.any { it.title == YtMusicRepository.PLAYLISTS_SHELF }
        val baseShelves = serverShelves.mapNotNull { shelf ->
            if (shelf.title != YtMusicRepository.PLAYLISTS_SHELF) {
                shelf
            } else {
                val reconciledItems = PlaylistSnapshotCache.reconcileLibraryPlaylistsShelf(listener, shelf.items)
                    .map { item ->
                        val bid = item.browseId
                        if (bid != null && PlaylistSnapshotCache.hasPendingMutations(listener, bid)) {
                            val localSub = localPlaylistsById[bid]?.subtitle?.takeIf(String::isNotBlank)
                                ?: existingShelfById[bid]?.subtitle?.takeIf(String::isNotBlank)
                            val localArt = localPlaylistsById[bid]?.thumbnailUrl?.takeIf(String::isNotBlank)
                                ?: existingShelfById[bid]?.thumbnailUrl?.takeIf(String::isNotBlank)
                            item.copy(
                                subtitle = localSub ?: item.subtitle,
                                thumbnailUrl = item.thumbnailUrl ?: localArt,
                            )
                        } else {
                            item
                        }
                    }
                if (reconciledItems.isEmpty()) null else shelf.copy(items = reconciledItems)
            }
        }
        return if (hasPlaylistsShelf) {
            baseShelves
        } else {
            val createdOnly = PlaylistSnapshotCache.reconcileLibraryPlaylistsShelf(listener, emptyList())
            if (createdOnly.isEmpty()) baseShelves
            else listOf(HomeShelf(YtMusicRepository.PLAYLISTS_SHELF, createdOnly)) + baseShelves
        }
    }

    internal fun clear(context: Context, listener: String? = null) {
        clearGeneration.incrementAndGet()
        if (listener == null) {
            memory.clear()
            runCatching { ReChordStoreBridge.store(context)?.clearKvNamespace(KV_NAMESPACE) }
            runCatching { cacheDir(context).deleteRecursively() }
            return
        }
        memory.remove(listener)
        runCatching { ReChordStoreBridge.store(context)?.deleteKvBlob(KV_NAMESPACE, snapshotKey(listener)) }
        val file = legacySnapshotFile(context, listener)
        runCatching { file.delete() }
        runCatching { File("${file.path}.bak").delete() }
    }

    internal fun encode(page: LibraryPage): String {
        val root = JSONObject()
        root.put("schema", SCHEMA)
        root.put("likedSongs", JSONArray().apply { page.likedSongs.forEach { put(encodeSong(it)) } })
        root.put("librarySongs", JSONArray().apply { page.librarySongs.forEach { put(encodeSong(it)) } })
        root.put("shelves", JSONArray().apply { page.shelves.forEach { put(encodeShelf(it)) } })
        return root.toString()
    }

    internal fun decode(raw: String): LibraryPage? {
        if (raw.isBlank()) return null
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (root.optInt("schema", -1) != SCHEMA) return null
        val likedSongs = decodeSongs(root.optJSONArray("likedSongs"))
        val librarySongs = decodeSongs(root.optJSONArray("librarySongs"))
        val shelves = decodeShelves(root.optJSONArray("shelves"))
        val page = LibraryPage(
            likedSongs = likedSongs,
            librarySongs = librarySongs,
            shelves = shelves,
            likedContinuation = null,
        )
        return page.takeUnless { it.isEmpty }
    }

    private fun encodeSong(song: Song): JSONObject = JSONObject().apply {
        put("videoId", song.videoId)
        put("title", song.title)
        put("artist", song.artist)
        song.thumbnailUrl?.let { put("thumbnailUrl", it) }
        song.durationText?.let { put("durationText", it) }
        song.albumName?.let { put("albumName", it) }
        song.albumId?.let { put("albumId", it) }
        song.artistId?.let { put("artistId", it) }
        if (song.isVideo) put("isVideo", true)
    }

    private fun decodeSongs(array: JSONArray?): List<Song> {
        if (array == null || array.length() == 0) return emptyList()
        val out = ArrayList<Song>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val videoId = obj.optString("videoId", "").takeIf(String::isNotBlank) ?: continue
            val title = obj.optString("title", "")
            val artist = obj.optString("artist", "")
            out.add(
                Song(
                    videoId = videoId,
                    title = title,
                    artist = artist,
                    thumbnailUrl = obj.optNullableString("thumbnailUrl"),
                    durationText = obj.optNullableString("durationText"),
                    artistId = obj.optNullableString("artistId"),
                    albumId = obj.optNullableString("albumId"),
                    albumName = obj.optNullableString("albumName"),
                    isVideo = obj.optBoolean("isVideo", false),
                ),
            )
        }
        return out
    }

    private fun encodeShelf(shelf: HomeShelf): JSONObject = JSONObject().apply {
        put("title", shelf.title)
        if (shelf.subtitle.isNotEmpty()) put("subtitle", shelf.subtitle)
        shelf.moreBrowseId?.let { put("moreBrowseId", it) }
        shelf.moreParams?.let { put("moreParams", it) }
        if (shelf.layout != ShelfLayout.CARDS) put("layout", shelf.layout.name)
        shelf.subjectBrowseId?.let { put("subjectBrowseId", it) }
        put("items", JSONArray().apply { shelf.items.forEach { put(encodeShelfItem(it)) } })
    }

    private fun decodeShelves(array: JSONArray?): List<HomeShelf> {
        if (array == null || array.length() == 0) return emptyList()
        val out = ArrayList<HomeShelf>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val title = obj.optString("title", "").takeIf(String::isNotBlank) ?: continue
            val layout = runCatching {
                ShelfLayout.valueOf(obj.optString("layout", ShelfLayout.CARDS.name))
            }.getOrDefault(ShelfLayout.CARDS)
            val items = decodeShelfItems(obj.optJSONArray("items"))
            out.add(
                HomeShelf(
                    title = title,
                    items = items,
                    subtitle = obj.optString("subtitle", ""),
                    moreBrowseId = obj.optNullableString("moreBrowseId"),
                    moreParams = obj.optNullableString("moreParams"),
                    layout = layout,
                    subjectBrowseId = obj.optNullableString("subjectBrowseId"),
                ),
            )
        }
        return out
    }

    private fun encodeShelfItem(item: ShelfItem): JSONObject = JSONObject().apply {
        put("title", item.title)
        if (item.subtitle.isNotEmpty()) put("subtitle", item.subtitle)
        item.thumbnailUrl?.let { put("thumbnailUrl", it) }
        item.videoId?.let { put("videoId", it) }
        item.browseId?.let { put("browseId", it) }
        if (item.isVideo) put("isVideo", true)
        item.albumTitle?.let { put("albumTitle", it) }
    }

    private fun decodeShelfItems(array: JSONArray?): List<ShelfItem> {
        if (array == null || array.length() == 0) return emptyList()
        val out = ArrayList<ShelfItem>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val title = obj.optString("title", "")
            out.add(
                ShelfItem(
                    title = title,
                    subtitle = obj.optString("subtitle", ""),
                    thumbnailUrl = obj.optNullableString("thumbnailUrl"),
                    videoId = obj.optNullableString("videoId"),
                    browseId = obj.optNullableString("browseId"),
                    isVideo = obj.optBoolean("isVideo", false),
                    albumTitle = obj.optNullableString("albumTitle"),
                ),
            )
        }
        return out
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (has(key) && !isNull(key)) optString(key, "").takeIf(String::isNotBlank) else null

    private fun cacheDir(context: Context): File = File(context.filesDir, DIR_NAME)

    private fun snapshotKey(listener: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(listener.toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        return "library-$digest"
    }

    private fun legacySnapshotFile(context: Context, listener: String): File =
        File(cacheDir(context), "${snapshotKey(listener)}.json")
}
