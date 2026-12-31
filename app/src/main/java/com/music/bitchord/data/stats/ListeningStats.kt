package com.music.bitchord.data.stats

import android.content.Context
import android.util.Log
import com.music.bitchord.data.ReChordStoreBridge
import com.music.bitchord.data.model.Song
import com.music.bitchord.rust.ReChordNative
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import uniffi.rechord_core.FfiListeningBucketPair
import uniffi.rechord_core.FfiRankedTrackResult
import uniffi.rechord_core.FfiReplayAggregate
import uniffi.rechord_core.StoreHandle
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What this device has listened to, kept on this device.
 *
 * ## Aggregates, not an event log
 *
 * The obvious shape for listening history is a row per play, summed up when
 * something asks. It is also the shape that grows without bound on a phone
 * nobody is going to garbage-collect: a year of ordinary listening is tens of
 * thousands of rows, and every one of them is carried around so that a page
 * almost nobody opens can add them up once.
 *
 * So the addition happens on the way in. A track's total is a counter that goes
 * up while it plays, and reading the Replay is a merge of a handful of already
 * finished sums rather than a pass over history. The cost of that is what any
 * aggregate costs: the raw plays are gone, so a question nobody thought of in
 * advance cannot be answered later. Every question Replay asks is here.
 *
 * ## One file per month
 *
 * Buckets are calendar months in the device's own time zone, one JSON file
 * each. That is what makes "this year" and "all time" the same operation on
 * different numbers of files, and it means the only bucket held in memory is
 * the one being written to — the rest are read, merged and released.
 *
 * A month is also the granularity below which nothing on the Replay page asks a
 * question. Days are still counted, as a total per day inside the bucket, which
 * is enough for "your biggest day" without a file per day to get there.
 *
 * ## Nothing leaves the device
 *
 * There is no upload, no account and no id. [Backup] can write the whole thing
 * out as JSON because the user asked it to, and that is the only way any of this
 * goes anywhere.
 */
object ListeningStats {

    private var legacyDirectory: File? = null

    @Volatile
    private var storeHandle: StoreHandle? = null

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * The month being written to, held open between samples.
     *
     * Guarded by its own lock rather than made thread-safe piecewise: a sample
     * touches four maps and two arrays and has to leave them agreeing with each
     * other, and the writer is one coroutine ticking every few seconds, so
     * there is nothing here for finer locking to win.
     */
    private var open: OpenBucket? = null

    private val lock = Any()

    /** Set when [open] has changes not yet on disk. */
    private var dirty = false

    /**
     * Where every write to this folder happens.
     *
     * Its own scope rather than the caller's, because the caller is the
     * playback service and its scope is the main thread. [writeLock] serialises
     * them so a flush and a month rollover cannot be halfway into the same file
     * at once.
     */
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Mutex()

    /**
     * Bumped by every completed write and every import, so [summary] can tell
     * whether the answer it already has is still the answer.
     */
    @Volatile
    private var version = 0L

    /** Bumped by [clearAll] so any queued background write from before the reset is dropped. */
    @Volatile
    private var clearGeneration = 0L

    private val _changes = MutableStateFlow(0L)

    /** Bumped by [clearAll] and [importAll] so Replay UI refreshes immediately. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    /** The last summary handed out, and what it was computed from. */
    @Volatile
    private var cached: Cached? = null

    private class Cached(
        val period: ReplayPeriod,
        val version: Long,
        val facts: Int,
        val day: LocalDate,
        val summary: ReplaySummary,
    )

    fun init(context: Context) {
        legacyDirectory = File(context.filesDir, DIRECTORY)
        storeHandle = ReChordStoreBridge.store(context)
        // Other devices' months, added in by [summary] and [year]; see PeerListening.
        PeerListening.init(context)
        // Opening a month means reading and parsing it, and the first thing to
        // ask for one is the playback sampler — on the main thread, a few
        // seconds into the first track. Done here instead, it has happened long
        // before anything is playing.
        writer.launch {
            ReChordStoreBridge.awaitMigrationOffMainThread()
            synchronized(lock) {
                importLegacyFilesLocked()
                bucketFor(YearMonth.now())
            }
        }
    }

    internal fun initForTesting(dir: File) {
        synchronized(lock) {
            dir.mkdirs()
            legacyDirectory = dir
            val testStore = ReChordStoreBridge.openIsolatedStore(File(dir, "listening_test.db"))
            storeHandle = testStore
            PeerListening.initForTesting(testStore, File(dir, "peers"))
            open = null
            dirty = false
            cached = null
            clearGeneration++
            version++
        }
    }

    private val ready: Boolean get() = storeHandle != null

    /** Lazy one-time import of any pre-Phase-3B `listening` JSON files before SQLite queries. */
    private fun importLegacyFilesLocked() {
        val store = storeHandle ?: return
        val dir = legacyDirectory ?: return
        if (!dir.isDirectory) return
        val files = dir.listFiles() ?: return
        val migrated = ArrayList<File>()
        for (file in files) {
            if (!file.isFile || !file.name.endsWith(".json")) continue
            val key = file.name.removeSuffix(".json")
            if (runCatching { YearMonth.parse(key) }.isFailure) continue
            val raw = runCatching { file.readText() }.getOrNull() ?: continue
            if (raw.isBlank()) continue
            val decoded = runCatching { json.decodeFromString(StoredBucket.serializer(), raw) }.getOrNull()
                ?: continue
            if (decoded.month.isNotBlank() &&
                runCatching {
                    store.mergeLegacyListeningBucket(key, raw, file.lastModified().coerceAtLeast(1L))
                }.isSuccess
            ) {
                migrated += file
            }
        }
        if (migrated.isNotEmpty() && runCatching { store.checkpointDurable() }.isSuccess) {
            migrated.forEach { file ->
                runCatching { file.renameTo(File(dir, "${file.name}.bak")) }
            }
        }
    }

    // ── Writing ─────────────────────────────────────────────────────────────

    /**
     * Adds [playedMs] of [song] to the current month.
     *
     * [countsAsPlay] separates the two things a listener means by "played". The
     * minutes are what actually came out of the speaker and are added on every
     * sample; a *play* is a whole listen and is counted once, by whoever is
     * watching the track rather than here — see [ListeningRecorder], which holds
     * the same threshold the scrobbler uses.
     */
    fun record(song: Song, playedMs: Long, countsAsPlay: Boolean) {
        if (!ready) return
        if (playedMs <= 0 && !countsAsPlay) return
        if (song.videoId.isBlank()) return
        val now = System.currentTimeMillis()
        val at = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val dayKey = "${at.year}-${"%02d".format(at.monthValue)}-${"%02d".format(at.dayOfMonth)}"
        synchronized(lock) {
            val bucket = bucketFor(YearMonth.from(at)) ?: return
            val track = bucket.tracks.getOrPut(song.videoId) {
                TrackEntry(
                    id = song.videoId,
                    title = song.title,
                    artist = song.artist,
                    album = song.albumName,
                    albumId = song.albumId,
                    artistId = song.artistId,
                    art = song.thumbnailUrl,
                )
            }
            track.ms += playedMs
            track.last = now
            // Filled in as it becomes known: a track queued from search reaches
            // the player with no album, and the lookup that finds one lands
            // while it is already playing. The entry was created without it.
            if (track.album == null) track.album = song.albumName
            if (track.albumId == null) track.albumId = song.albumId
            if (track.artistId == null) track.artistId = song.artistId
            if (track.art == null) track.art = song.thumbnailUrl
            if (countsAsPlay) track.plays++

            // Day-level sub-bucket for the track.
            val trackDay = bucket.trackDays.computeIfAbsent(dayKey) { DayStats() }
            trackDay.ms += playedMs
            if (countsAsPlay) trackDay.plays++

            // Also populate per-entity days map so weekRange() can read it.
            track.days.computeIfAbsent(dayKey) { DayStats() }.also { d ->
                d.ms += playedMs
                if (countsAsPlay) d.plays++
            }

            // The lead artist, not the credit as a string. A track billed
            // "Cheema Y & Gur Sidhu" is not a third artist who happens to share
            // both their names, and filing it as one is how a chart lists the
            // same person twice — once solo and again in each collaboration —
            // with their listening split between the rows.
            //
            // The *lead* rather than everyone named, which is the reading the
            // rest of the app already makes: a row's artist id points at
            // whoever its page opens, and crediting a feature the same as a
            // headline act puts a guest verse on a chart of what someone
            // listens to.
            primaryArtist(song.artist)?.let { name ->
                // Asked here rather than in the recorder, because here is where
                // the credit has already been reduced to a person: asking about
                // "Cheema Y & Gur Sidhu" gets a picture of nobody and a genre of
                // nothing.
                ArtistFacts.noticed(name)
                val artist = bucket.artists.getOrPut(name.lowercase(Locale.ROOT)) {
                    NameEntry(name = name, art = song.thumbnailUrl)
                }
                artist.ms += playedMs
                if (countsAsPlay) artist.plays++
                if (artist.id == null) artist.id = song.artistId

                // Day-level sub-bucket for the artist.
                val artistDay = bucket.artistDays.computeIfAbsent(dayKey) { DayStats() }
                artistDay.ms += playedMs
                if (countsAsPlay) artistDay.plays++

                // Also populate per-entity days map so weekRange() can read it.
                artist.days.computeIfAbsent(dayKey) { DayStats() }.also { d ->
                    d.ms += playedMs
                    if (countsAsPlay) d.plays++
                }
            }

            song.albumName?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
                // Keyed on albumId when available (stable across artist-credit
                // variations), falling back to name+artist for local files.
                val key = albumKey(song.albumId, name, song.artist)
                val album = bucket.albums.getOrPut(key) {
                    NameEntry(name = name, sub = song.artist, art = song.thumbnailUrl)
                }
                album.ms += playedMs
                if (countsAsPlay) album.plays++
                if (album.id == null) album.id = song.albumId

                // Day-level sub-bucket for the album.
                val albumDay = bucket.albumDays.computeIfAbsent(dayKey) { DayStats() }
                albumDay.ms += playedMs
                if (countsAsPlay) albumDay.plays++

                // Also populate per-entity days map so weekRange() can read it.
                album.days.computeIfAbsent(dayKey) { DayStats() }.also { d ->
                    d.ms += playedMs
                    if (countsAsPlay) d.plays++
                }
            }

            bucket.hours[at.hour] += playedMs
            val day = at.dayOfMonth
            bucket.days[day] = (bucket.days[day] ?: 0L) + playedMs
            dirty = true
        }
    }

    /**
     * Writes the open month out, if anything has changed.
     *
     * Called on a cadence rather than on every sample: the numbers are worth
     * losing a few seconds of, and a music player has better uses for its disk
     * than re-serialising a month every time a track ticks over.
     */
    fun flush() {
        pending()?.let { (key, snapshot, expectedGeneration) ->
            writer.launch { write(key, snapshot, expectedGeneration) }
        }
    }

    /** As [flush], for a caller that is about to read back what it wrote. */
    private suspend fun flushAndAwait() {
        pending()?.let { (key, snapshot, expectedGeneration) ->
            writer.launch { write(key, snapshot, expectedGeneration) }.join()
        }
    }

    /** The open month as bytes-to-be, or null when nothing has changed. */
    private fun pending(): Triple<String, StoredBucket, Long>? {
        if (!ready) return null
        return synchronized(lock) {
            if (!dirty) return null
            val bucket = open ?: return null
            dirty = false
            Triple(bucket.key, bucket.snapshot(), clearGeneration)
        }
    }

    /**
     * Permanently removes all on-device listening buckets and resets cached summaries.
     * Serialized with [writeLock] and [clearGeneration] so in-flight or queued flushes
     * from before the reset cannot recreate deleted files.
     */
    suspend fun clearAll() = withContext(Dispatchers.IO) {
        writeLock.withLock {
            synchronized(lock) {
                open = null
                dirty = false
                cached = null
                clearGeneration++
                version++
                storeHandle?.let { runCatching { it.clearListeningBuckets() } }
                legacyDirectory?.listFiles()?.forEach { file ->
                    if (file.isFile && (file.name.endsWith(".json") || file.name.endsWith(".tmp") || file.name.endsWith(".json.bak"))) {
                        runCatching { file.delete() }
                    }
                }
            }
        }
        _changes.value++
    }

    private suspend fun write(
        key: String,
        snapshot: StoredBucket,
        expectedGeneration: Long = clearGeneration,
    ) = writeLock.withLock {
        if (clearGeneration != expectedGeneration) return@withLock
        val store = storeHandle ?: return@withLock
        runCatching {
            val encoded = json.encodeToString(StoredBucket.serializer(), snapshot)
            store.putListeningBucket(key, encoded, System.currentTimeMillis())
            legacyDirectory?.let { dir ->
                val legacy = File(dir, "$key.json")
                if (legacy.isFile && runCatching { store.checkpointDurable() }.isSuccess) {
                    runCatching { legacy.renameTo(File(dir, "${legacy.name}.bak")) }
                }
            }
            version++
        }.onFailure { Log.w(TAG, "Could not write listening bucket $key", it) }
    }

    /** The bucket for [month], loading or creating it and retiring the last one. Returns null on SQLite read error so writes cannot clobber history. */
    private fun bucketFor(month: YearMonth): OpenBucket? {
        val key = month.toString()
        open?.takeIf { it.key == key }?.let { return it }
        // The month rolled over mid-session. Whatever the last one still held
        // has to reach disk before it is dropped on the floor.
        open?.let { previous ->
            val stale = previous.snapshot()
            val expectedGeneration = clearGeneration
            writer.launch { write(previous.key, stale, expectedGeneration) }
        }
        val loaded = when (val res = readStatus(key)) {
            is ReadStatus.Found -> res.bucket
            is ReadStatus.Missing -> StoredBucket(month = key)
            is ReadStatus.Error -> return null
        }
        return OpenBucket.of(key, loaded).also {
            open = it
            prune()
        }
    }

    // ── Reading ─────────────────────────────────────────────────────────────

    /**
     * The Replay for [period], merged off disk.
     *
     * Off the main thread and off the open bucket both: the months it needs are
     * files, and the one being written to is flushed first so that the page
     * agrees with what has just been playing.
     */
    suspend fun summary(period: ReplayPeriod): ReplaySummary = withContext(Dispatchers.IO) {
        ReChordStoreBridge.awaitMigrationOffMainThread()
        flushAndAwait()
        val store = storeHandle ?: return@withContext emptySummary(period, LocalDate.now())
        synchronized(lock) { importLegacyFilesLocked() }
        // Ensure peer legacy files (if any) are also imported before Rust queries SQLite.
        PeerListening.months()

        val startVersion = version
        val today = LocalDate.now()
        val facts = ArtistFacts.revision.value
        cached?.takeIf {
            it.period == period && it.version == startVersion && it.facts == facts && it.day == today
        }?.let { return@withContext it.summary }

        val targetMonths: List<String>
        val rangeStart: String?
        val rangeEnd: String?
        if (period.needsDayFilter()) {
            val range = period.range(today)!!
            rangeStart = range.first.toString()
            rangeEnd = range.second.toString()
            targetMonths = allMonths().filter { month ->
                val start = month.atDay(1)
                val end = month.atEndOfMonth()
                !(end < range.first || start > range.second)
            }.map { it.toString() }
        } else {
            rangeStart = null
            rangeEnd = null
            targetMonths = allMonths().filter { period.covers(it, today) }.map { it.toString() }
        }

        val agg = runCatching {
            store.computeReplaySummary(targetMonths, rangeStart, rangeEnd)
        }.onFailure { Log.w(TAG, "Rust Replay summary query failed", it) }
            .getOrNull() ?: return@withContext emptySummary(period, today)

        mapAggregateToSummary(agg, period, today).also {
            if (version == startVersion) {
                cached = Cached(period, startVersion, facts, today, it)
            }
        }
    }

    private val DAILY_LABEL_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

    /**
     * Single-day listening summary (used by Receiptify's "Today" period) without
     * altering [ReplayPeriod]'s 4-tab Replay screen picker.
     */
    suspend fun summaryForDay(day: LocalDate = LocalDate.now()): ReplaySummary = withContext(Dispatchers.IO) {
        ReChordStoreBridge.awaitMigrationOffMainThread()
        flushAndAwait()
        val label = day.format(DAILY_LABEL_FORMAT)
        val store = storeHandle ?: return@withContext emptySummary(ReplayPeriod.THIS_WEEK, day).copy(label = label)
        synchronized(lock) { importLegacyFilesLocked() }
        PeerListening.months()

        val dayStr = day.toString()
        val targetMonths = listOf(YearMonth.from(day).toString())
        val agg = runCatching {
            store.computeReplaySummary(targetMonths, dayStr, dayStr)
        }.onFailure { Log.w(TAG, "Rust Replay daily summary query failed", it) }
            .getOrNull() ?: return@withContext emptySummary(ReplayPeriod.THIS_WEEK, day).copy(label = label)

        mapAggregateToSummary(agg, ReplayPeriod.THIS_WEEK, day).copy(label = label)
    }

    suspend fun year(year: Int): ReplayYearData = withContext(Dispatchers.IO) {
        ReChordStoreBridge.awaitMigrationOffMainThread()
        flushAndAwait()
        val today = LocalDate.now()
        val store = storeHandle ?: return@withContext ReplayYearData(
            year = year,
            summary = emptySummary(ReplayPeriod.THIS_YEAR, today).copy(label = year.toString()),
            dayMs = emptyMap(),
            monthTops = emptyList(),
            busiestDaySong = null,
        )
        synchronized(lock) { importLegacyFilesLocked() }
        PeerListening.months()

        val yr = runCatching { store.computeReplayYear(year) }
            .onFailure { Log.w(TAG, "Rust Replay year query failed", it) }
            .getOrNull()
            ?: return@withContext ReplayYearData(
                year = year,
                summary = emptySummary(ReplayPeriod.THIS_YEAR, today).copy(label = year.toString()),
                dayMs = emptyMap(),
                monthTops = emptyList(),
                busiestDaySong = null,
            )

        val summary = mapAggregateToSummary(yr.summary, ReplayPeriod.THIS_YEAR, today)
            .copy(label = year.toString())
        val monthTops = yr.monthTops.mapNotNull { mt ->
            val ym = runCatching { YearMonth.parse(mt.month) }.getOrNull() ?: return@mapNotNull null
            ReplayMonthTop(ym, mapRankedTrack(mt.song))
        }
        val busiestDaySong = yr.busiestDaySongId?.let { bestId ->
            summary.songs.firstOrNull { it.song.videoId == bestId }?.song
        }
        ReplayYearData(year, summary, yr.dayMs, monthTops, busiestDaySong)
    }

    private fun emptySummary(period: ReplayPeriod, today: LocalDate): ReplaySummary = ReplaySummary(
        period = period,
        label = period.label(today),
        totalMs = 0L,
        totalPlays = 0,
        songs = emptyList(),
        artists = emptyList(),
        albums = emptyList(),
        genres = emptyList(),
        hourOfDay = List(24) { 0L },
        busiestDay = null,
        busiestDayMs = 0L,
        distinctSongs = 0,
        distinctArtists = 0,
        distinctAlbums = 0,
        since = null,
    )

    private fun mapRankedTrack(t: FfiRankedTrackResult): RankedSong = RankedSong(
        song = Song(
            videoId = t.id,
            title = t.title,
            artist = t.artist,
            thumbnailUrl = t.art,
            artistId = t.artistId,
            albumId = t.albumId,
            albumName = t.album,
        ),
        ms = t.ms,
        plays = t.plays,
    )

    private fun mapAggregateToSummary(
        agg: FfiReplayAggregate,
        period: ReplayPeriod,
        today: LocalDate,
    ): ReplaySummary {
        val rankedSongs = agg.songs.map(::mapRankedTrack)
        val rankedArtists = agg.artists.map { entry ->
            RankedEntry(
                title = entry.name,
                subtitle = entry.sub,
                artworkUrl = ArtistFacts.imageFor(entry.name) ?: entry.art,
                browseId = entry.id ?: ArtistFacts.browseIdFor(entry.name),
                ms = entry.ms,
                plays = entry.plays,
            )
        }
        val rankedAlbums = agg.albums.map { entry ->
            RankedEntry(entry.name, entry.sub, entry.art, entry.id, entry.ms, entry.plays)
        }

        val genreMs = LinkedHashMap<String, Long>()
        val genrePlays = LinkedHashMap<String, Int>()
        val genreArt = LinkedHashMap<String, String?>()
        rankedArtists.forEach { artist ->
            ArtistFacts.genresFor(artist.title).forEach { genre ->
                genreMs[genre] = (genreMs[genre] ?: 0L) + artist.ms
                genrePlays[genre] = (genrePlays[genre] ?: 0) + artist.plays
                if (genreArt[genre] == null) genreArt[genre] = artist.artworkUrl
            }
        }
        rankedArtists.take(ARTISTS_TO_RESOLVE)
            .filter { it.artworkUrl == null || it.browseId == null }
            .forEach { ArtistFacts.noticed(it.title) }

        val rankedGenres = genreMs.entries
            .sortedByDescending { it.value }
            .map {
                RankedEntry(
                    title = it.key,
                    subtitle = null,
                    artworkUrl = genreArt[it.key],
                    browseId = null,
                    ms = it.value,
                    plays = genrePlays[it.key] ?: 0,
                )
            }

        return ReplaySummary(
            period = period,
            label = period.label(today),
            totalMs = agg.totalMs,
            totalPlays = agg.totalPlays,
            songs = rankedSongs,
            artists = rankedArtists,
            albums = rankedAlbums,
            genres = rankedGenres,
            hourOfDay = agg.hourOfDay,
            busiestDay = agg.busiestDay,
            busiestDayMs = agg.busiestDayMs,
            distinctSongs = rankedSongs.size,
            distinctArtists = rankedArtists.size,
            distinctAlbums = rankedAlbums.size,
            since = agg.earliest,
        )
    }

    /** Every month with listening stored on this device, oldest first. */
    fun months(): List<YearMonth> {
        val store = storeHandle ?: return emptyList()
        synchronized(lock) { importLegacyFilesLocked() }
        return runCatching {
            store.listListeningMonths()
                .mapNotNull { runCatching { YearMonth.parse(it) }.getOrNull() }
                .sorted()
        }.onFailure { Log.w(TAG, "Failed to list listening months", it) }
            .getOrDefault(emptyList())
    }

    /**
     * Every month with listening on this device or any other synced to it,
     * oldest first: what the Replay reads, where [months] is what this device
     * owns and uploads.
     */
    fun allMonths(): List<YearMonth> = (months() + PeerListening.months()).distinct().sorted()

    /**
     * Another device's months have been downloaded or dropped: the summary
     * held is no longer the answer. See [PeerListening].
     */
    fun peersChanged() {
        synchronized(lock) {
            version++
            cached = null
        }
        _peerRevision.update { it + 1 }
    }

    private val _peerRevision = MutableStateFlow(0)

    /** Bumped by [peersChanged], for a page that should redraw when it does. */
    val peerRevision: StateFlow<Int> = _peerRevision.asStateFlow()

    private sealed interface ReadStatus {
        data class Found(val bucket: StoredBucket) : ReadStatus
        data object Missing : ReadStatus
        data object Error : ReadStatus
    }

    private fun read(key: String): StoredBucket? = (readStatus(key) as? ReadStatus.Found)?.bucket

    private fun readStatus(key: String): ReadStatus {
        val store = storeHandle ?: return ReadStatus.Error
        val sqlResult = runCatching { store.getListeningBucket(key) }
        if (sqlResult.isFailure) {
            Log.w(TAG, "Failed to read listening bucket $key from SQLite", sqlResult.exceptionOrNull())
            return ReadStatus.Error
        }
        val raw = sqlResult.getOrNull()
        if (raw != null) {
            val parsed = runCatching { json.decodeFromString(StoredBucket.serializer(), raw) }
                .onFailure { Log.w(TAG, "Discarding unreadable listening bucket $key", it) }
                .getOrNull()
            return if (parsed != null) ReadStatus.Found(parsed) else ReadStatus.Missing
        }
        val legacy = legacyDirectory?.let { File(it, "$key.json") }
        if (legacy != null && legacy.isFile) {
            val legacyRaw = runCatching { legacy.readText() }.getOrNull() ?: return ReadStatus.Error
            val parsed = runCatching { json.decodeFromString(StoredBucket.serializer(), legacyRaw) }
                .onFailure { Log.w(TAG, "Discarding unreadable legacy listening bucket $key", it) }
                .getOrNull() ?: return ReadStatus.Missing
            val imported = runCatching {
                store.mergeLegacyListeningBucket(key, legacyRaw, legacy.lastModified().coerceAtLeast(1L))
                store.checkpointDurable()
                true
            }.getOrDefault(false)
            if (imported) {
                runCatching { legacy.renameTo(File(legacy.parentFile, "${legacy.name}.bak")) }
            }
            return ReadStatus.Found(parsed)
        }
        return ReadStatus.Missing
    }

    // ── Housekeeping ────────────────────────────────────────────────────────

    private fun prune() {
        storeHandle?.let { runCatching { it.pruneListeningMonths(KEEP_MONTHS.toLong()) } }
        val bucket = open ?: return
        bucket.tracks.trimTo(MAX_TRACKS) { it.ms }
        bucket.artists.trimTo(MAX_NAMES) { it.ms }
        bucket.albums.trimTo(MAX_NAMES) { it.ms }
    }

    /**
     * [this] keyed by [key], with anything that lands on the same key added
     * together rather than overwriting.
     *
     * Needed because a key is *recomputed* on load rather than read back from
     * the file — see [NameEntry.key]. Two entries written under different keys
     * by an older build can therefore arrive at the same key now, and the
     * obvious `associateByTo` would silently drop one of their totals.
     */
    private inline fun <T : Any> List<T>.mergedBy(
        into: LinkedHashMap<String, T>,
        key: (T) -> String,
    ): LinkedHashMap<String, T> {
        forEach { entry ->
            val k = key(entry)
            val existing = into[k]
            if (existing == null) {
                into[k] = entry
            } else {
                @Suppress("UNCHECKED_CAST")
                (existing as NameEntry).absorb(entry as NameEntry)
            }
        }
        return into
    }

    private inline fun <K, V> MutableMap<K, V>.trimTo(limit: Int, crossinline weight: (V) -> Long) {
        if (size <= limit) return
        entries.sortedBy { weight(it.value) }
            .take(size - limit)
            .forEach { remove(it.key) }
    }

    // ── Backup ──────────────────────────────────────────────────────────────

    /** Flushes pending in-memory plays so single-month streaming sync sees current files. */
    internal suspend fun flushForSync() {
        if (!ready) return
        flushAndAwait()
    }

    /** Reads one own month bucket without loading all months into heap simultaneously. */
    internal fun readOwnMonth(month: String): StoredBucket? {
        if (!ready) return null
        return read(month)
    }

    /** Replaces all stored months from pre-written canonical JSON files in [sourceDir]. */
    internal fun importFromDirectory(sourceDir: File) {
        val store = storeHandle ?: throw IllegalStateException("Listening store is not initialized")
        synchronized(lock) {
            val pairs = ArrayList<FfiListeningBucketPair>()
            sourceDir.listFiles()?.forEach { file ->
                if (!file.isFile || !file.name.endsWith(".json")) return@forEach
                val key = runCatching { YearMonth.parse(file.name.removeSuffix(".json")).toString() }
                    .getOrNull() ?: return@forEach
                val raw = file.readText()
                require(raw.isNotBlank()) { "Staged listening bucket $key is blank" }
                // Validate JSON before replacing live DB state.
                json.decodeFromString(StoredBucket.serializer(), raw)
                pairs += FfiListeningBucketPair(key, raw)
            }
            store.replaceAllListeningBuckets(pairs)
            open = null
            dirty = false
            clearGeneration++
            version++
            cached = null
            legacyDirectory?.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(".json") || file.name.endsWith(".tmp") || file.name.endsWith(".json.bak"))) {
                    runCatching { file.delete() }
                }
            }
            runCatching { store.checkpointDurable() }
                .onFailure { Log.w(TAG, "Post-restore WAL checkpoint busy; data is committed", it) }
            _changes.update { it + 1 }
        }
    }

    /** Every bucket, for [Backup]. */
    suspend fun exportAll(): List<StoredBucket> {
        ReChordStoreBridge.awaitMigrationOffMainThread()
        val store = storeHandle ?: return emptyList()
        flushAndAwait()
        synchronized(lock) { importLegacyFilesLocked() }
        return store.exportAllListeningBuckets().mapNotNull { raw ->
            runCatching { json.decodeFromString(StoredBucket.serializer(), raw) }.getOrNull()
        }
    }

    /**
     * Replaces everything held with [buckets].
     *
     * A replace rather than a merge, and deliberately so: an import is a restore
     * onto a new device, and two copies of the same month added together would
     * silently double every number on the page with no way to tell afterwards.
     */
    fun importAll(buckets: List<StoredBucket>) {
        val store = storeHandle ?: throw IllegalStateException("Listening store is not initialized")
        synchronized(lock) {
            val pairs = buckets.mapNotNull { bucket ->
                val key = runCatching { YearMonth.parse(bucket.month).toString() }.getOrNull()
                    ?: return@mapNotNull null
                FfiListeningBucketPair(key, json.encodeToString(StoredBucket.serializer(), bucket))
            }
            store.replaceAllListeningBuckets(pairs)
            open = null
            dirty = false
            clearGeneration++
            version++
            cached = null
            legacyDirectory?.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(".json") || file.name.endsWith(".tmp") || file.name.endsWith(".json.bak"))) {
                    runCatching { file.delete() }
                }
            }
            runCatching { store.checkpointDurable() }
                .onFailure { Log.w(TAG, "Post-import WAL checkpoint busy; data is committed", it) }
        }
        _changes.value++
    }

    // ── Shapes ──────────────────────────────────────────────────────────────

    /**
     * The open month, in mutable form.
     *
     * Apart from [StoredBucket] because the stored shape is a schema and this
     * one is a working set: a counter that goes up thousands of times a session
     * wants to be a `var` in a map, and a file format wants to be immutable and
     * boring.
     */
    private class OpenBucket(
        val key: String,
        val tracks: MutableMap<String, TrackEntry>,
        val artists: MutableMap<String, NameEntry>,
        val albums: MutableMap<String, NameEntry>,
        val hours: LongArray,
        val days: MutableMap<Int, Long>,
        /** Per-day sub-buckets for track/artist/album. Key: "YYYY-MM-DD". */
        val trackDays: MutableMap<String, DayStats> = mutableMapOf(),
        val artistDays: MutableMap<String, DayStats> = mutableMapOf(),
        val albumDays: MutableMap<String, DayStats> = mutableMapOf(),
    ) {
        fun snapshot() = StoredBucket(
            month = key,
            tracks = tracks.values.toList(),
            artists = artists.map { (key, entry) -> entry.copy(key = key) },
            albums = albums.map { (key, entry) -> entry.copy(key = key) },
            hours = hours.toList(),
            days = days.toMap(),
            trackDays = trackDays.mapValues { it.value },
            artistDays = artistDays.mapValues { it.value },
            albumDays = albumDays.mapValues { it.value },
        )

        companion object {
            fun of(key: String, stored: StoredBucket) = OpenBucket(
                key = key,
                tracks = stored.tracks.associateByTo(LinkedHashMap()) { it.id },
                // Re-keyed on the lead artist, so entries a previous build
                // filed under a whole credit fold into the person on read
                // instead of sitting beside them forever.
                artists = stored.artists
                    .map { it.copy(name = primaryArtist(it.name) ?: it.name) }
                    .mergedBy(LinkedHashMap()) { it.name.lowercase(Locale.ROOT) },
                albums = stored.albums.mergedBy(LinkedHashMap()) { albumKey(it.id, it.name, it.sub.orEmpty()) },
                hours = LongArray(24) { stored.hours.getOrElse(it) { 0L } },
                days = stored.days.toMutableMap(),
                trackDays = stored.trackDays?.toMutableMap() ?: mutableMapOf(),
                artistDays = stored.artistDays?.toMutableMap() ?: mutableMapOf(),
                albumDays = stored.albumDays?.toMutableMap() ?: mutableMapOf(),
            )
        }
    }

    // Replay multi-month/peer aggregation lives in Rust (`rechord-store::stats`).

    /**
     * How an album is filed: uses [albumId] as the primary key when available
     * (stable across different artist-credit strings), falling back to name+artist
     * for local files that have no ID.
     *
     * Joined on a NUL rather than a space, because that is the one character
     * neither half can contain: with a space, "Greatest Hits" by "Vol 2" and
     * "Greatest Hits Vol" by "2" are the same key. Contrived, but the class of
     * bug is not, and a separator that cannot collide costs nothing.
     *
     * Concatenated rather than interpolated so the separator is visible in the
     * source — a NUL inside a template string is an invisible character in the
     * middle of a line, which is exactly how this file spent a while being
     * treated as a binary by every tool that looked at it.
     */
    private fun albumKey(name: String, artist: String): String =
        name.lowercase(Locale.ROOT) + ALBUM_KEY_SEPARATOR + artist.lowercase(Locale.ROOT)

    /** @see albumKey(albumId, name, artist) — overload for keyed lookups. */
    private fun albumKey(albumId: String?, name: String, artist: String): String =
        albumId?.let { it } ?: albumKey(name, artist)

    /**
     * Which row of the song chart [entry] is added into.
     *
     * A track's id, except for a file on the device: its id is a `content://`
     * or `file://` address that only means something on the phone that played
     * it, so the same song played from two phones' storage would otherwise be
     * two rows. Those fold by title and artist instead.
     */
    internal fun mergeKey(entry: TrackEntry): String =
        if (entry.id.startsWith("content://") || entry.id.startsWith("file://")) {
            "local" + ALBUM_KEY_SEPARATOR + albumKey(entry.title, entry.artist)
        } else {
            entry.id
        }

    /**
     * [albums] with every entry that would be drawn as the same row folded into one.
     *
     * Filing by [albumKey] (id first) keeps one release apart from another, but
     * it also keeps one album apart from *itself*: a month written before the
     * track carried an album id files it by name, a later month files it by id,
     * and YouTube hands out more than one id for the same record. Over a year
     * those land as two entries with the same title and artist, which splits the
     * album's minutes across two rows and gives the Replay list two items with
     * the same key, which Compose answers by crashing.
     *
     * Entries with an id go first so the one that survives can still open the
     * album page; among those, the most played one's picture and id win.
     * Copies are folded, never the entries passed in.
     */
    internal fun foldAlbumsByTitle(albums: Collection<NameEntry>): List<NameEntry> {
        val folded = LinkedHashMap<String, NameEntry>()
        albums
            .sortedWith(compareByDescending<NameEntry> { it.id != null }.thenByDescending { it.ms })
            .forEach { entry ->
                val key = albumKey(entry.name, entry.sub.orEmpty())
                val existing = folded[key]
                if (existing == null) {
                    folded[key] = entry.copy(days = entry.days.mapValuesTo(mutableMapOf()) { it.value.copy() })
                } else {
                    existing.absorb(entry)
                }
            }
        return folded.values.toList()
    }

    /** @see albumKey */
    private val ALBUM_KEY_SEPARATOR = Char(UNIT_SEPARATOR).toString()

    /**
     * ASCII 0x1F, which exists for exactly this and cannot occur in a title.
     *
     * Built from its code point rather than written as an escape: a control
     * character spelt out in a string literal is an invisible byte in the
     * middle of a line, and this file spent a while being treated as a binary
     * by every tool that looked at it because of one.
     */
    private const val UNIT_SEPARATOR = 31

    /**
     * The people named on a track's credit.
     *
     * Split conservatively, and on punctuation rather than on words: `,`, `&`,
     * `x` and the feature markers are how every catalogue this app reads joins
     * two artists, while " and " and " with " are as often part of a band's
     * actual name — "Florence and the Machine", "Nick Cave and the Bad Seeds" —
     * so they are left alone. A name is still split wrongly now and then
     * ("Simon & Garfunkel"), which costs one duplicated chart row; not splitting
     * at all costs a row for every collaboration anyone has ever recorded.
     */
    fun primaryArtist(credit: String): String? {
        lastCredit?.let { (raw, name) -> if (raw == credit) return name }
        val name = ReChordNative.replayPrimaryArtist(credit)
        lastCredit = credit to name
        return name
    }

    @Volatile
    private var lastCredit: Pair<String, String?>? = null

    private const val TAG = "BitChordListening"
    private const val DIRECTORY = "listening"

    /** How far down the artist chart a page opening will send lookups for. */
    private const val ARTISTS_TO_RESOLVE = 15

    /** Three years, which is longer than "all time" means to most people. */
    private const val KEEP_MONTHS = 36

    /**
     * Per-month caps. Generous enough that nobody reaches them by listening,
     * tight enough that a bucket stays well under a hundred kilobytes.
     */
    private const val MAX_TRACKS = 600
    private const val MAX_NAMES = 400
}

/** Daily-level listening for a single track or artist. */
@Serializable
public data class DayStats(
    var ms: Long = 0L,
    var plays: Int = 0,
)

/** One track's totals inside a bucket. */
@Serializable
data class TrackEntry(
    val id: String,
    val title: String = "",
    val artist: String = "",
    var album: String? = null,
    var albumId: String? = null,
    var artistId: String? = null,
    var art: String? = null,
    var ms: Long = 0L,
    var plays: Int = 0,
    var last: Long = 0L,
    /** Per-day breakdown for weekly queries. Key: "YYYY-MM-DD". */
    var days: MutableMap<String, DayStats> = mutableMapOf(),
) {
    fun absorb(other: TrackEntry) {
        ms += other.ms
        plays += other.plays
        last = maxOf(last, other.last)
        if (album == null) album = other.album
        if (albumId == null) albumId = other.albumId
        if (artistId == null) artistId = other.artistId
        if (art == null) art = other.art
        // Merge per-day sub-buckets.
        if (other.days.isNotEmpty()) {
            other.days.forEach { (dateKey, stats) ->
                days.computeIfAbsent(dateKey) { DayStats() }.also { existing ->
                    existing.ms += stats.ms
                    existing.plays += stats.plays
                }
            }
        }
    }

    /** Sum ms/plays for days that fall within [range]. Falls back to full totals if .days is empty. */
    fun weekRange(range: Pair<LocalDate, LocalDate>): Pair<Long, Int> {
        var totalMs = 0L
        var totalPlays = 0
        if (days.isNotEmpty()) {
            for ((dateStr, stats) in days) {
                val date = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
                if (date >= range.first && date <= range.second) {
                    totalMs += stats.ms
                    totalPlays += stats.plays
                }
            }
        } else {
            // Legacy data: .days was never populated — use overall totals.
            return ms to plays
        }
        return totalMs to totalPlays
    }
}

/**
 * One artist's or album's totals.
 *
 * [key] is the map key it was stored under. Written for a reader's benefit and
 * for anything downstream of an export; it is deliberately *not* read back.
 *
 * Reading it was the original design, on the reasoning that a stored key cannot
 * be spelt differently by a later build. What that actually buys is the
 * opposite: an entry keyed by an older build keeps its old key forever, so the
 * same artist ends up in two rows the moment the spelling changes and there is
 * no way back. Recomputing on load means a change heals itself — see
 * [OpenBucket.of] and the merge it does on the way in.
 */
@Serializable
data class NameEntry(
    val name: String = "",
    val sub: String? = null,
    var art: String? = null,
    var id: String? = null,
    var ms: Long = 0L,
    var plays: Int = 0,
    val key: String? = null,
    /** Per-day breakdown for weekly queries. Key: "YYYY-MM-DD". */
    var days: MutableMap<String, DayStats> = mutableMapOf(),
) {
    fun absorb(other: NameEntry) {
        ms += other.ms
        plays += other.plays
        if (art == null) art = other.art
        if (id == null) id = other.id
        // Merge per-day sub-buckets.
        if (other.days.isNotEmpty()) {
            other.days.forEach { (dateKey, stats) ->
                days.computeIfAbsent(dateKey) { DayStats() }.also { existing ->
                    existing.ms += stats.ms
                    existing.plays += stats.plays
                }
            }
        }
    }

    /** Sum ms/plays for days that fall within [range]. Falls back to full totals if .days is empty. */
    fun weekRange(range: Pair<LocalDate, LocalDate>): Pair<Long, Int> {
        var totalMs = 0L
        var totalPlays = 0
        if (days.isNotEmpty()) {
            for ((dateStr, stats) in days) {
                val date = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
                if (date >= range.first && date <= range.second) {
                    totalMs += stats.ms
                    totalPlays += stats.plays
                }
            }
        } else {
            // Legacy data: .days was never populated — use overall totals.
            return ms to plays
        }
        return totalMs to totalPlays
    }
}

/** One calendar month on disk. */
@Serializable
data class StoredBucket(
    val version: Int = 1,
    val month: String,
    val tracks: List<TrackEntry> = emptyList(),
    val artists: List<NameEntry> = emptyList(),
    val albums: List<NameEntry> = emptyList(),
    /** Milliseconds played per hour of the day, 0..23. */
    val hours: List<Long> = List(24) { 0L },
    /** Milliseconds played per day of the month. */
    val days: Map<Int, Long> = emptyMap(),
    /** Per-day sub-buckets for tracks. Key: "YYYY-MM-DD". */
    val trackDays: Map<String, DayStats>? = null,
    /** Per-day sub-buckets for artists. Key: "YYYY-MM-DD". */
    val artistDays: Map<String, DayStats>? = null,
    /** Per-day sub-buckets for albums. Key: "YYYY-MM-DD". */
    val albumDays: Map<String, DayStats>? = null,
)

/** A row on one of the four charts. */
data class RankedEntry(
    val title: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val browseId: String?,
    val ms: Long,
    val plays: Int,
)

/** A calendar year, for the Replay year story. See [ListeningStats.year]. */
data class ReplayYearData(
    val year: Int,
    val summary: ReplaySummary,
    /** Milliseconds listened per day, keyed `YYYY-MM-DD`. Days with nothing are absent. */
    val dayMs: Map<String, Long>,
    /** Each month's top song, oldest month first. Months with nothing are absent. */
    val monthTops: List<ReplayMonthTop>,
    /** The song played most on [ReplaySummary.busiestDay], when the months kept per-day counts. */
    val busiestDaySong: Song?,
)

/** One month's top song. */
data class ReplayMonthTop(val month: YearMonth, val song: RankedSong)

/** A song row, which keeps the whole [Song] so tapping it can play it. */
data class RankedSong(val song: Song, val ms: Long, val plays: Int)

/** How far back a Replay reaches. */
enum class ReplayPeriod(val chip: String) {
    THIS_WEEK("This week"),
    THIS_MONTH("This month"),
    THIS_YEAR("This year"),
    ALL_TIME("All time"),
    ;

    /** The inclusive date range this period covers. Null for ALL_TIME. */
    fun range(today: LocalDate): Pair<LocalDate, LocalDate>? = when (this) {
        THIS_WEEK -> {
            val start = today.with(java.time.DayOfWeek.MONDAY)
            start to today
        }
        THIS_MONTH -> {
            val ym = YearMonth.from(today)
            ym.atDay(1) to ym.atEndOfMonth()
        }
        THIS_YEAR -> LocalDate.of(today.year, 1, 1) to LocalDate.of(today.year, 12, 31)
        ALL_TIME -> null
    }

    fun covers(month: YearMonth, today: LocalDate): Boolean = when (this) {
        THIS_WEEK -> {
            val range = month.atDay(1)..month.atEndOfMonth()
            val weekStart = today.with(java.time.DayOfWeek.MONDAY)
            val weekEnd = today
            !(weekEnd < range.start || weekStart > range.endInclusive)
        }
        THIS_MONTH -> month == YearMonth.from(today)
        THIS_YEAR -> month.year == today.year
        ALL_TIME -> true
    }

    /** Whether this period needs day-level filtering (week spans potentially multiple months). */
    fun needsDayFilter(): Boolean = this == THIS_WEEK

    fun label(today: LocalDate): String = when (this) {
        THIS_WEEK -> "This week"
        THIS_MONTH -> YearMonth.from(today).month.name.lowercase(Locale.ROOT)
            .replaceFirstChar { it.uppercase(Locale.ROOT) } + " ${today.year}"
        THIS_YEAR -> today.year.toString()
        ALL_TIME -> "All time"
    }
}

/**
 * Everything the Replay page and the stories draw, worked out once.
 *
 * Deliberately a plain value with the charts already sorted: the stories flip
 * between eight views of the same numbers, and recomputing a ranking per page
 * would put a sort on the swipe.
 */
data class ReplaySummary(
    val period: ReplayPeriod,
    val label: String,
    val totalMs: Long,
    val totalPlays: Int,
    val songs: List<RankedSong>,
    val artists: List<RankedEntry>,
    val albums: List<RankedEntry>,
    val genres: List<RankedEntry>,
    val hourOfDay: List<Long>,
    /** `YYYY-MM-DD` of the day with the most listening, or null. */
    val busiestDay: String?,
    val busiestDayMs: Long,
    val distinctSongs: Int,
    val distinctArtists: Int,
    val distinctAlbums: Int,
    /** The earliest month with anything in it, `YYYY-MM`. */
    val since: String?,
) {
    val minutes: Long get() = totalMs / 60_000
    val hours: Long get() = totalMs / 3_600_000

    /**
     * Whether there is anything at all to draw.
     *
     * One track is enough. There was a minimum here — five minutes, on the
     * reasoning that a chart of two songs is not a chart — and it was wrong in
     * the only way that matters: someone who has just played a couple of songs
     * and gone looking for the page they heard about is told they have not
     * listened to anything, which is both untrue and indistinguishable from the
     * feature being broken. A small Replay is a small Replay, and it grows.
     */
    val isEmpty: Boolean get() = songs.isEmpty()

    /** The hour of the day with the most listening, or null if nothing was. */
    val peakHour: Int? get() = hourOfDay.withIndex()
        .filter { it.value > 0 }
        .maxByOrNull { it.value }
        ?.index
}
