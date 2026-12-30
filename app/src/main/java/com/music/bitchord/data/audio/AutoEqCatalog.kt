package com.music.bitchord.data.audio

import android.content.Context
import com.music.bitchord.data.Http
import com.music.bitchord.playback.FilterKind
import com.music.bitchord.playback.MAX_PARAMETRIC_BANDS
import com.music.bitchord.playback.ParametricBand
import com.music.bitchord.playback.PeqParseResult
import com.music.bitchord.playback.PeqProfile
import com.music.bitchord.playback.PeqProfileParser
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Headphone form-factor filter categories matching official AutoEq directories. */
enum class AutoEqCategory(val wireValue: String) {
    ALL("all"),
    OVER_EAR("over-ear"),
    IN_EAR("in-ear"),
    EARBUD("earbud"),
    ;

    companion object {
        fun fromWire(raw: String): AutoEqCategory = when (raw.trim().lowercase(Locale.ROOT)) {
            "over-ear", "overear" -> OVER_EAR
            "in-ear", "inear" -> IN_EAR
            "earbud", "earbuds" -> EARBUD
            else -> OVER_EAR
        }
    }
}

/**
 * One headphone/IEM equalization entry from the bundled offline AutoEq catalog
 * or from an opt-in live `jaakkopasanen/AutoEq` index sync.
 *
 * Bundled entries carry pre-parsed [bands] and apply instantaneously offline.
 * Live-synced entries that are not in the bundled baseline carry [remotePath]
 * and fetch their official `* ParametricEQ.txt` on tap, then save permanently
 * inside `AppSettings.equalizerPeqProfiles`.
 */
data class AutoEqEntry(
    val id: String,
    val name: String,
    val source: String,
    val category: AutoEqCategory,
    val preampDb: Float,
    val bands: List<ParametricBand>,
    /** Relative encoded folder path under `results/` (e.g. `HypetheSonics/GRAS%20RA0045%20in-ear/1MORE%20EVO`) for remote-only entries. */
    val remotePath: String? = null,
) {
    val isBundledOffline: Boolean
        get() = bands.isNotEmpty()

    fun toPeqProfile(): PeqProfile = PeqProfile(
        id = id,
        name = name,
        preampDb = preampDb,
        bands = bands,
    )
}

sealed class AutoEqSyncResult {
    data class Success(val totalEntries: Int, val addedFromRemote: Int) : AutoEqSyncResult()
    data class Failure(val reason: String) : AutoEqSyncResult()
}

/**
 * Hybrid offline + opt-in live-sync catalog backed by MIT-licensed official
 * `jaakkopasanen/AutoEq` measurements (`oratory1990`, `Crinacle`, `RTINGS` bundled offline;
 * full `results/INDEX.md` + on-demand `ParametricEQ.txt` when the user taps Sync).
 */
object AutoEqCatalog {

    // Use .bin suffix (gzip-compressed UTF-8 JSON) so AAPT2/AGP never strips .gz or decompresses the asset.
    private const val ASSET_NAME = "autoeq_profiles.bin"
    private const val REMOTE_CACHE_FILE = "autoeq_remote_index_v1.json"
    private const val AUTOEQ_RAW_RESULTS_BASE =
        "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results"
    private const val AUTOEQ_INDEX_URL = "$AUTOEQ_RAW_RESULTS_BASE/INDEX.md"
    private const val MAX_REMOTE_INDEX_BYTES = 4 * 1024 * 1024
    private const val MAX_REMOTE_PROFILE_BYTES = 256 * 1024

    private val whitespaceRegex = Regex("\\s+")
    private val nonAlnumRegex = Regex("[^a-z0-9]")
    private val slugRegex = Regex("[^a-z0-9]+")

    private val lock = Any()
    @Volatile private var cachedEntries: List<AutoEqEntry>? = null
    @Volatile private var cachedHasRemote: Boolean = false
    @Volatile private var inflightSync: CompletableDeferred<AutoEqSyncResult>? = null

    private val httpClient: HttpClient by lazy {
        HttpClient(OkHttp) {
            engine {
                preconfigured = Http.client.newBuilder()
                    .connectTimeout(12, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .callTimeout(25, TimeUnit.SECONDS)
                    .build()
            }
        }
    }

    /** Clears the in-memory parsed catalog on low memory / UI hidden (re-reads lazily on next open). */
    fun trimMemory() {
        synchronized(lock) {
            cachedEntries = null
            cachedHasRemote = false
        }
    }

    /** Loads the bundled offline catalog merged with any previously synced local index cache. */
    suspend fun load(context: Context): List<AutoEqEntry> {
        cachedEntries?.let { return it }
        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            cachedEntries?.let { return@withContext it }
            val bundled = runCatching {
                appContext.assets.open(ASSET_NAME).use { parseGzipCatalogStream(it) }
            }.getOrDefault(emptyList())

            val remoteFile = File(appContext.filesDir, REMOTE_CACHE_FILE)
            val remote = if (remoteFile.isFile) {
                runCatching {
                    remoteFile.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                        parseRemoteIndexCacheJson(reader.readText())
                    }
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            val merged = mergeCatalogs(bundled, remote)
            if (merged.isNotEmpty()) {
                synchronized(lock) {
                    cachedEntries?.let { return@withContext it }
                    cachedEntries = merged
                    cachedHasRemote = remote.isNotEmpty()
                }
            }
            merged
        }
    }

    /**
     * Opt-in one-tap sync against official `jaakkopasanen/AutoEq` `results/INDEX.md`.
     * Singleflight coalesced; never caches offline/HTTP failures; retains bundled + prior cache on error.
     */
    suspend fun syncLatestIndex(context: Context): AutoEqSyncResult {
        val (deferred, isOwner) = synchronized(lock) {
            val active = inflightSync
            if (active != null) {
                active to false
            } else {
                CompletableDeferred<AutoEqSyncResult>().also { inflightSync = it } to true
            }
        }
        if (!isOwner) return deferred.await()

        val appContext = context.applicationContext
        var finalResult: AutoEqSyncResult? = null
        try {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val markdown = httpClient.prepareGet(AUTOEQ_INDEX_URL).execute { response ->
                        if (!response.status.isSuccess()) {
                            return@execute Result.failure<String>(IllegalStateException("HTTP ${response.status.value}"))
                        }
                        val text = readBoundedUtf8(response.bodyAsChannel(), MAX_REMOTE_INDEX_BYTES)
                            ?: return@execute Result.failure<String>(IllegalStateException("Index too large"))
                        Result.success(text)
                    }.getOrElse { err ->
                        return@runCatching AutoEqSyncResult.Failure(err.message ?: "Sync failed")
                    }
                    val remoteEntries = parseAutoEqIndexMarkdown(markdown)
                    if (remoteEntries.isEmpty()) {
                        return@runCatching AutoEqSyncResult.Failure("No AutoEq entries found")
                    }
                    val bundled = runCatching {
                        appContext.assets.open(ASSET_NAME).use { parseGzipCatalogStream(it) }
                    }.getOrDefault(emptyList())
                    val merged = mergeCatalogs(bundled, remoteEntries)
                    val addedCount = (merged.size - bundled.size).coerceAtLeast(0)

                    // Write atomically via temp file so partial writes never corrupt the cache.
                    val serialized = serializeRemoteIndexCacheJson(remoteEntries)
                    val target = File(appContext.filesDir, REMOTE_CACHE_FILE)
                    val tmp = File(appContext.filesDir, "$REMOTE_CACHE_FILE.tmp")
                    tmp.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                        writer.write(serialized)
                    }
                    if (!tmp.renameTo(target)) {
                        target.writeText(serialized, StandardCharsets.UTF_8)
                        tmp.delete()
                    }

                    synchronized(lock) {
                        cachedEntries = merged
                        cachedHasRemote = true
                    }
                    AutoEqSyncResult.Success(totalEntries = merged.size, addedFromRemote = addedCount)
                }.getOrElse { err ->
                    AutoEqSyncResult.Failure(err.message ?: "Sync failed")
                }
            }
            finalResult = result
            return result
        } finally {
            synchronized(lock) {
                if (inflightSync === deferred) inflightSync = null
            }
            if (!deferred.isCompleted) {
                deferred.complete(finalResult ?: AutoEqSyncResult.Failure("Sync cancelled"))
            }
        }
    }

    /**
     * Resolves an [AutoEqEntry] into a ready-to-apply [PeqProfile]:
     * - Bundled offline entries convert immediately with zero I/O.
     * - Remote-only entries download their official `* ParametricEQ.txt` via Ktor and parse it
     *   through [PeqProfileParser.parse] so all sanitization and band bounds stay identical.
     */
    suspend fun resolveProfile(entry: AutoEqEntry): Result<PeqProfile> {
        if (entry.isBundledOffline) return Result.success(entry.toPeqProfile())
        val path = entry.remotePath?.trim()?.takeIf { it.isNotEmpty() }
            ?: return Result.failure(IllegalStateException("Missing remote path"))
        val url = buildRemoteParametricUrl(path)
            ?: return Result.failure(IllegalArgumentException("Invalid AutoEq path"))
        return withContext(Dispatchers.IO) {
            runCatching {
                val body = httpClient.prepareGet(url).execute { response ->
                    if (!response.status.isSuccess()) {
                        error("HTTP ${response.status.value}")
                    }
                    readBoundedUtf8(response.bodyAsChannel(), MAX_REMOTE_PROFILE_BYTES)
                        ?: error("Profile too large")
                }
                when (val parsed = PeqProfileParser.parse(body, fallbackName = entry.name) { _, _ -> entry.id }) {
                    is PeqParseResult.Success -> {
                        val profile = parsed.profiles.firstOrNull()
                            ?: error("Empty ParametricEQ profile")
                        profile.copy(id = entry.id, name = entry.name)
                    }
                    is PeqParseResult.Failure -> error(parsed.reason)
                }
            }
        }
    }

    private suspend fun readBoundedUtf8(channel: ByteReadChannel, maxBytes: Int): String? {
        val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = channel.readAvailable(buffer, 0, buffer.size)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    internal fun buildRemoteParametricUrl(encodedFolderPath: String): String? {
        val clean = encodedFolderPath.trim().removePrefix("./").trim('/')
        if (clean.isEmpty() || clean.contains("..")) return null
        val modelSegment = clean.substringAfterLast('/').takeIf { it.isNotEmpty() } ?: return null
        return "$AUTOEQ_RAW_RESULTS_BASE/$clean/${modelSegment}%20ParametricEQ.txt"
    }

    internal fun parseGzipCatalogStream(stream: InputStream): List<AutoEqEntry> {
        GZIPInputStream(stream).use { gz ->
            BufferedReader(InputStreamReader(gz, StandardCharsets.UTF_8)).use { reader ->
                return parseCatalogJson(reader.readText())
            }
        }
    }

    internal fun parseCatalogJson(rawJson: String): List<AutoEqEntry> {
        val arr = runCatching { JSONArray(rawJson) }.getOrNull() ?: return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim().takeIf { it.isNotEmpty() } ?: continue
                val name = obj.optString("n", "").trim().takeIf { it.isNotEmpty() } ?: continue
                val source = obj.optString("s", "AutoEq").trim().ifEmpty { "AutoEq" }
                val category = AutoEqCategory.fromWire(obj.optString("c", "over-ear"))
                val preampRaw = obj.optDouble("p", 0.0).toFloat()
                val preamp = if (preampRaw.isFinite()) preampRaw.coerceIn(-24f, 24f) else 0f
                val bandsArr = obj.optJSONArray("b") ?: continue
                val bands = buildList(bandsArr.length().coerceAtMost(MAX_PARAMETRIC_BANDS)) {
                    for (j in 0 until bandsArr.length().coerceAtMost(MAX_PARAMETRIC_BANDS)) {
                        val tuple = bandsArr.optJSONArray(j) ?: continue
                        if (tuple.length() < 4) continue
                        val kind = when (tuple.optString(0, "PK").uppercase(Locale.ROOT)) {
                            "LS" -> FilterKind.LOW_SHELF
                            "HS" -> FilterKind.HIGH_SHELF
                            else -> FilterKind.BELL
                        }
                        val freq = tuple.optDouble(1, 1000.0).toFloat()
                            .takeIf { it.isFinite() }?.coerceIn(20f, 20_000f) ?: continue
                        val gain = tuple.optDouble(2, 0.0).toFloat()
                            .takeIf { it.isFinite() }?.coerceIn(-24f, 24f) ?: continue
                        val q = tuple.optDouble(3, 0.707).toFloat()
                            .takeIf { it.isFinite() }?.coerceIn(0.1f, 20f) ?: 0.707f
                        add(ParametricBand(kind = kind, frequencyHz = freq, gainDb = gain, q = q))
                    }
                }
                if (bands.isEmpty()) continue
                add(
                    AutoEqEntry(
                        id = id,
                        name = name,
                        source = source,
                        category = category,
                        preampDb = preamp,
                        bands = bands,
                        remotePath = null,
                    ),
                )
            }
        }
    }

    /**
     * Parses official `jaakkopasanen/AutoEq` `results/INDEX.md` lines of the form:
     * `- [1MORE Aero (ANC On)](./HypetheSonics/GRAS%20RA0045%20in-ear/1MORE%20Aero%20(ANC%20On)) by HypetheSonics on GRAS RA0045`
     * Handles balanced parentheses inside both the display name and the relative URL.
     */
    internal fun parseAutoEqIndexMarkdown(markdown: String): List<AutoEqEntry> {
        val seen = HashSet<String>()
        val result = ArrayList<AutoEqEntry>()
        for (rawLine in markdown.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("- [")) continue
            val closeBracket = line.indexOf("](./", startIndex = 3)
            if (closeBracket <= 3) continue
            val name = line.substring(3, closeBracket).trim()
            if (name.isEmpty()) continue

            val urlStart = closeBracket + 4 // skip "](./"
            var depth = 1
            var i = urlStart
            while (i < line.length && depth > 0) {
                when (line[i]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                if (depth > 0) i++
            }
            if (depth != 0 || i <= urlStart) continue
            val remotePath = line.substring(urlStart, i).trim()
            if (remotePath.isEmpty() || remotePath.contains("..")) continue

            val tail = line.substring((i + 1).coerceAtMost(line.length)).trim()
            val rawSource = tail.removePrefix("by ").substringBefore(" on ").trim()
                .ifEmpty { remotePath.substringBefore('/').replace("%20", " ") }
            val source = normalizeSourceLabel(rawSource)
            val category = inferCategoryFromPath(remotePath)

            val dedupeKey = "${normalizeSearchKey(name)}|${source.lowercase(Locale.ROOT)}"
            if (!seen.add(dedupeKey)) continue

            result.add(
                AutoEqEntry(
                    id = stableId(source, name),
                    name = name,
                    source = source,
                    category = category,
                    preampDb = 0f,
                    bands = emptyList(),
                    remotePath = remotePath,
                ),
            )
        }
        return result
    }

    /**
     * Merges bundled offline entries with live-synced remote index entries:
     * - Every bundled entry stays offline-instant (full bands preserved).
     * - Remote entries whose normalized model name is not already present in [bundled] are appended
     *   (deduped by model name so the search list stays clean and concise).
     */
    internal fun mergeCatalogs(
        bundled: List<AutoEqEntry>,
        remote: List<AutoEqEntry>,
    ): List<AutoEqEntry> {
        if (remote.isEmpty()) return bundled
        if (bundled.isEmpty()) return remote.sortedBy { it.name.lowercase(Locale.ROOT) }
        val seenNames = HashSet<String>(bundled.size + remote.size)
        val merged = ArrayList<AutoEqEntry>(bundled.size + remote.size / 2)
        for (entry in bundled) {
            seenNames.add(normalizeSearchKey(entry.name))
            merged.add(entry)
        }
        for (entry in remote) {
            val key = normalizeSearchKey(entry.name)
            if (seenNames.add(key)) {
                merged.add(entry)
            }
        }
        merged.sortBy { it.name.lowercase(Locale.ROOT) }
        return merged
    }

    /**
     * Token-aware search & category filter across thousands of models:
     * supports queries like `"xm5"`, `"hd 600"`, `"hd600"`, `"moondrop blessing"`, or `"oratory"`.
     */
    fun filterCatalog(
        entries: List<AutoEqEntry>,
        query: String,
        category: AutoEqCategory,
    ): List<AutoEqEntry> {
        val tokens = query.trim().lowercase(Locale.ROOT)
            .split(whitespaceRegex)
            .filter { it.isNotEmpty() }
        val compactQuery = if (tokens.size == 1) tokens[0].replace(nonAlnumRegex, "") else ""

        return entries.filter { entry ->
            if (category != AutoEqCategory.ALL && entry.category != category) return@filter false
            if (tokens.isEmpty()) return@filter true
            val hay = "${entry.name} ${entry.source}".lowercase(Locale.ROOT)
            if (tokens.all { token -> hay.contains(token) }) return@filter true
            if (compactQuery.length >= 3) {
                val compactName = entry.name.lowercase(Locale.ROOT).replace(nonAlnumRegex, "")
                compactName.contains(compactQuery)
            } else {
                false
            }
        }
    }

    private fun parseRemoteIndexCacheJson(raw: String): List<AutoEqEntry> {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").takeIf { it.isNotBlank() } ?: continue
                val name = obj.optString("n", "").takeIf { it.isNotBlank() } ?: continue
                val source = obj.optString("s", "AutoEq").ifBlank { "AutoEq" }
                val category = AutoEqCategory.fromWire(obj.optString("c", "over-ear"))
                val path = obj.optString("r", "").takeIf { it.isNotBlank() } ?: continue
                add(
                    AutoEqEntry(
                        id = id,
                        name = name,
                        source = source,
                        category = category,
                        preampDb = 0f,
                        bands = emptyList(),
                        remotePath = path,
                    ),
                )
            }
        }
    }

    private fun serializeRemoteIndexCacheJson(entries: List<AutoEqEntry>): String {
        val arr = JSONArray()
        for (entry in entries) {
            val path = entry.remotePath ?: continue
            val obj = JSONObject()
            obj.put("id", entry.id)
            obj.put("n", entry.name)
            obj.put("s", entry.source)
            obj.put("c", entry.category.wireValue)
            obj.put("r", path)
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun normalizeSourceLabel(raw: String): String = when (raw.lowercase(Locale.ROOT)) {
        "oratory1990" -> "oratory1990"
        "crinacle" -> "Crinacle"
        "rtings" -> "RTINGS"
        else -> raw
    }

    private fun inferCategoryFromPath(remotePath: String): AutoEqCategory {
        // Check only parent directory segments so model names containing "Earbuds" under in-ear/ are not misfiled.
        val parentDirs = remotePath.substringBeforeLast('/', "").lowercase(Locale.ROOT)
        return when {
            parentDirs.contains("earbud") -> AutoEqCategory.EARBUD
            parentDirs.contains("in-ear") || parentDirs.contains("inear") -> AutoEqCategory.IN_EAR
            else -> AutoEqCategory.OVER_EAR
        }
    }

    private fun normalizeSearchKey(name: String): String =
        name.trim().replace(whitespaceRegex, " ").lowercase(Locale.ROOT)

    private fun stableId(source: String, name: String): String {
        val slug = name.lowercase(Locale.ROOT)
            .replace(slugRegex, "_")
            .trim('_')
            .take(24)
            .ifEmpty { "model" }
        val digest = MessageDigest.getInstance("SHA-1")
            .digest("$source|$name".toByteArray(StandardCharsets.UTF_8))
            .take(5)
            .joinToString("") { "%02x".format(it) }
        return "autoeq_${slug}_$digest"
    }
}
