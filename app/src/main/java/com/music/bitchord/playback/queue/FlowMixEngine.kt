package com.music.bitchord.playback.queue

import com.music.bitchord.data.model.FlowMood
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.TopPickMood
import com.music.bitchord.data.stats.RankedSong
import com.music.bitchord.playback.SessionTasteFeedback
import kotlin.random.Random

/**
 * Pure seed-selection and offline-queue builder for ReChord **FLOW**.
 *
 * Kept deterministic when [seedRandom] is fixed so unit tests can assert seed
 * ranking, artist spacing, time-of-day weighting, and offline genre filtering
 * without touching Android services or network sockets.
 */
object FlowMixEngine {

    private const val DEFAULT_OFFLINE_QUEUE_LIMIT = 40

    private val MOOD_KEYWORDS: Map<FlowMood, Set<String>> = mapOf(
        FlowMood.CHILL to setOf(
            "chill", "ambient", "acoustic", "lo-fi", "lofi", "jazz", "bossa",
            "ballad", "piano", "folk", "downtempo", "soft", "easy", "soul", "relax",
        ),
        FlowMood.FOCUS to setOf(
            "instrumental", "classical", "ambient", "soundtrack", "score", "piano",
            "lo-fi", "lofi", "study", "minimal", "post-rock", "electronic", "orchestral",
        ),
        FlowMood.ENERGY to setOf(
            "rock", "metal", "pop", "dance", "edm", "electronic", "hip-hop", "hip hop",
            "rap", "punk", "funk", "house", "techno", "dnb", "drum", "workout", "trap",
        ),
        FlowMood.LATE_NIGHT to setOf(
            "r&b", "rnb", "soul", "jazz", "ambient", "chill", "lo-fi", "lofi",
            "synthwave", "dream", "trip-hop", "indie", "night", "electronic", "blues",
        ),
    )

    /** Maps a FLOW mood to its closest YouTube Music [TopPickMood] station. */
    fun mappedTopPickMood(mood: FlowMood): TopPickMood = when (mood) {
        FlowMood.FOR_YOU -> TopPickMood.FEEL_GOOD
        FlowMood.CHILL -> TopPickMood.CHILL
        FlowMood.FOCUS -> TopPickMood.FOCUS
        FlowMood.ENERGY -> TopPickMood.ENERGY
        FlowMood.LATE_NIGHT -> TopPickMood.AFTER_HOURS
        FlowMood.DISCOVERY -> TopPickMood.FEEL_GOOD
    }

    /**
     * Picks up to [limit] online seed tracks for [mood] using time-of-day taste,
     * listening stats, and recent history.
     *
     * - [FlowMood.FOR_YOU] boosts tracks & artists the user finishes at the
     *   current hour (`timeOfDayVideoIds` / `timeOfDayArtistKeys`).
     * - [FlowMood.DISCOVERY] deliberately skips the user's top-3 most-replayed
     *   hits when deeper history exists so radio expands into fresher territory.
     * - [FlowMood.LATE_NIGHT] prioritizes time-of-day night tracks when present.
     */
    fun selectFlowSeeds(
        mood: FlowMood,
        timeOfDayVideoIds: Set<String>,
        timeOfDayArtistKeys: Set<String>,
        topSongs: List<RankedSong>,
        recentSongs: List<Song> = emptyList(),
        seedRandom: Long = 0L,
        limit: Int = 3,
    ): List<Song> {
        if (limit <= 0) return emptyList()
        val rng = Random(seedRandom)

        val candidates = LinkedHashMap<String, Pair<Song, Double>>()
        val topOrdered = topSongs.sortedByDescending { it.ms }

        topOrdered.forEachIndexed { index, ranked ->
            val song = ranked.song
            if (song.videoId.isBlank() || song.isDirectFilePlayback) return@forEachIndexed
            val artistKey = SessionTasteFeedback.primaryArtistKey(song)
            val todTrackBoost = if (song.videoId in timeOfDayVideoIds) 4.0 else 0.0
            val todArtistBoost = if (artistKey.isNotBlank() && artistKey in timeOfDayArtistKeys) 2.0 else 0.0
            val baseScore = when (mood) {
                FlowMood.DISCOVERY -> {
                    // Demote the top 3 overplayed favorites when deeper history exists.
                    val rankWeight = if (topOrdered.size > 5 && index < 3) 0.35 else 2.5
                    rankWeight + (1.0 / (1 + ranked.plays.coerceAtLeast(1))) * 3.0 + todArtistBoost * 0.5
                }
                FlowMood.FOR_YOU -> {
                    val rankWeight = (1.0 - (index.toDouble() / (topOrdered.size.coerceAtLeast(1) + 2))) * 3.0
                    rankWeight + todTrackBoost + todArtistBoost
                }
                FlowMood.LATE_NIGHT -> {
                    val keywordBoost = if (matchesMood(song, mood)) 3.0 else 0.0
                    1.5 + todTrackBoost * 1.2 + todArtistBoost + keywordBoost
                }
                FlowMood.CHILL, FlowMood.FOCUS, FlowMood.ENERGY -> {
                    val keywordBoost = if (matchesMood(song, mood)) 4.5 else 0.0
                    1.0 + keywordBoost + todTrackBoost * 0.6 + todArtistBoost * 0.5
                }
            }
            candidates[song.videoId] = song to (baseScore + rng.nextDouble(0.0, 0.75))
        }

        recentSongs.forEachIndexed { index, song ->
            if (song.videoId.isBlank() || song.isDirectFilePlayback) return@forEachIndexed
            if (song.videoId in candidates) return@forEachIndexed
            val artistKey = SessionTasteFeedback.primaryArtistKey(song)
            val todBoost = if (song.videoId in timeOfDayVideoIds) 3.0
            else if (artistKey.isNotBlank() && artistKey in timeOfDayArtistKeys) 1.5
            else 0.0
            val keywordBoost = if (matchesMood(song, mood)) 3.5 else 0.0
            val recency = (1.0 - (index.toDouble() / (recentSongs.size.coerceAtLeast(1) + 2))) * 2.0
            val score = recency + todBoost + keywordBoost + rng.nextDouble(0.0, 0.75)
            candidates[song.videoId] = song to score
        }

        if (candidates.isEmpty()) return emptyList()

        val sorted = candidates.values
            .sortedByDescending { it.second }
            .map { it.first }

        // Keep seed artists distinct so radio pulls from varied corners of taste.
        val picked = ArrayList<Song>(limit)
        val seenArtists = HashSet<String>()
        for (song in sorted) {
            val key = SessionTasteFeedback.primaryArtistKey(song)
            if (key.isBlank() || seenArtists.add(key)) {
                picked.add(song)
                if (picked.size >= limit) return picked
            }
        }
        for (song in sorted) {
            if (picked.none { it.videoId == song.videoId }) {
                picked.add(song)
                if (picked.size >= limit) break
            }
        }
        return picked
    }

    /**
     * Builds an offline / `LOCAL_ONLY` FLOW queue from local and downloaded
     * tracks, prioritizing mood-matching genres and time-of-day favorites (or
     * least-played gems for [FlowMood.DISCOVERY]) and falling back to a spaced
     * shuffle of the full library so offline FLOW never dead-ends when tags are
     * sparse.
     */
    fun buildOfflineFlowQueue(
        mood: FlowMood,
        librarySongs: List<Song>,
        playCounts: Map<String, Int> = emptyMap(),
        timeOfDayVideoIds: Set<String> = emptySet(),
        seedRandom: Long = 0L,
        limit: Int = DEFAULT_OFFLINE_QUEUE_LIMIT,
    ): List<Song> {
        if (librarySongs.isEmpty() || limit <= 0) return emptyList()
        val seenIds = HashSet<String>(librarySongs.size)
        val seenSigs = HashSet<String>(librarySongs.size)
        val deduped = librarySongs.filter { song ->
            if (song.videoId.isBlank() || !seenIds.add(song.videoId)) return@filter false
            val sig = "${song.title.trim().lowercase()}|${song.artist.trim().lowercase()}"
            song.title.isBlank() || seenSigs.add(sig)
        }
        if (deduped.isEmpty()) return emptyList()

        val rng = Random(seedRandom)
        val primary = ArrayList<Song>()
        val secondary = ArrayList<Song>()

        when (mood) {
            FlowMood.DISCOVERY -> {
                // Shuffle first, then rely on TimSort's stability to preserve randomized order among ties.
                val sortedByPlayCount = deduped.shuffled(rng).sortedBy { playCounts[it.videoId] ?: 0 }
                val cutoff = maxOf(1, (sortedByPlayCount.size + 1) / 2)
                primary.addAll(sortedByPlayCount.take(cutoff))
                secondary.addAll(sortedByPlayCount.drop(cutoff))
            }
            FlowMood.FOR_YOU -> {
                for (song in deduped) {
                    val plays = playCounts[song.videoId] ?: 0
                    if (song.videoId in timeOfDayVideoIds || plays > 0) {
                        primary.add(song)
                    } else {
                        secondary.add(song)
                    }
                }
                primary.shuffle(rng)
                secondary.shuffle(rng)
            }
            FlowMood.CHILL, FlowMood.FOCUS, FlowMood.ENERGY, FlowMood.LATE_NIGHT -> {
                for (song in deduped) {
                    val matched = matchesMood(song, mood) ||
                        (mood == FlowMood.LATE_NIGHT && song.videoId in timeOfDayVideoIds)
                    if (matched) primary.add(song) else secondary.add(song)
                }
                primary.shuffle(rng)
                secondary.shuffle(rng)
            }
        }

        val primarySpaced = spaceArtists(primary, limit)
        val remainingLimit = (limit - primarySpaced.size).coerceAtLeast(0)
        if (remainingLimit == 0 || secondary.isEmpty()) return primarySpaced
        return primarySpaced + spaceArtists(secondary, remainingLimit)
    }

    /**
     * Reorders up to [limit] tracks greedily so back-to-back tracks from the
     * same primary artist are avoided whenever another artist is available.
     */
    internal fun spaceArtists(songs: List<Song>, limit: Int = songs.size): List<Song> {
        val targetSize = minOf(songs.size, limit.coerceAtLeast(0))
        if (targetSize <= 2) return songs.take(targetSize)
        val remaining = ArrayDeque(songs)
        val out = ArrayList<Song>(targetSize)
        var lastArtist: String? = null
        while (remaining.isNotEmpty() && out.size < targetSize) {
            val pickIndex = if (lastArtist.isNullOrBlank()) {
                0
            } else {
                remaining.indexOfFirst {
                    val artist = SessionTasteFeedback.primaryArtistKey(it)
                    artist.isBlank() || artist != lastArtist
                }.takeIf { it >= 0 } ?: 0
            }
            val next = remaining.removeAt(pickIndex)
            out.add(next)
            lastArtist = SessionTasteFeedback.primaryArtistKey(next)
        }
        return out
    }

    private fun matchesMood(song: Song, mood: FlowMood): Boolean {
        val keywords = MOOD_KEYWORDS[mood] ?: return false
        val haystack = buildString {
            song.localGenre?.let { append(it.lowercase()).append(' ') }
            append(song.title.lowercase()).append(' ')
            song.albumName?.let { append(it.lowercase()).append(' ') }
        }
        val tokens = haystack.split(TOKEN_SPLIT_REGEX).filterTo(HashSet()) { it.isNotEmpty() }
        return keywords.any { kw ->
            if (' ' in kw || '-' in kw || '&' in kw) {
                containsWholePhrase(haystack, kw)
            } else {
                kw in tokens
            }
        }
    }

    private fun containsWholePhrase(haystack: String, phrase: String): Boolean {
        var index = haystack.indexOf(phrase)
        while (index >= 0) {
            val beforeOk = index == 0 || !haystack[index - 1].isLetterOrDigit()
            val end = index + phrase.length
            val afterOk = end >= haystack.length || !haystack[end].isLetterOrDigit()
            if (beforeOk && afterOk) return true
            index = haystack.indexOf(phrase, startIndex = index + 1)
        }
        return false
    }

    private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9&]+")
}
