package com.music.bitchord.data.model

import kotlinx.serialization.Serializable

/**
 * Mood presets for ReChord FLOW — an endless one-tap mix grounded in the
 * listener's history, time-of-day taste, and offline library.
 */
@Serializable
enum class FlowMood {
    FOR_YOU,
    CHILL,
    FOCUS,
    ENERGY,
    LATE_NIGHT,
    DISCOVERY,
}

/**
 * Lightweight persisted snapshot of a track pinned to Home's Speed Dial grid.
 *
 * Storing the minimal display metadata alongside [videoId] guarantees a pinned
 * tile always renders (and can always be unpinned) even if the track rolls out
 * of Recents or after restoring a backup without listening history.
 */
@Serializable
data class PinnedSpeedDialTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String? = null,
    val localUri: String? = null,
    val localAlbumArtwork: String? = null,
) {
    fun toSong(): Song = Song(
        videoId = videoId,
        title = title,
        artist = artist,
        thumbnailUrl = thumbnailUrl,
        localUri = localUri,
        localAlbumArtwork = localAlbumArtwork,
    )
}

fun Song.toPinnedSpeedDialTrack(): PinnedSpeedDialTrack = PinnedSpeedDialTrack(
    videoId = videoId,
    title = title,
    artist = artist,
    thumbnailUrl = thumbnailUrl,
    localUri = localUri,
    localAlbumArtwork = localAlbumArtwork,
)

/**
 * Builds the up-to-[limit] Speed Dial list: user-pinned tracks first (in pin
 * order), followed by top-played tracks, then recent/local fallbacks, deduped
 * by `videoId` and normalized title+artist so the same recording never occupies
 * two tiles.
 *
 * Pinned entries prefer the live [Song] from [topPlayed]/[recentSongs]/[localSongs]
 * when available, falling back to [PinnedSpeedDialTrack.toSong] so pins never
 * vanish invisibly while still counting toward the pin cap.
 */
fun selectSpeedDialSongs(
    pinned: List<PinnedSpeedDialTrack>,
    topPlayed: List<Song>,
    recentSongs: List<Song> = emptyList(),
    localSongs: List<Song> = emptyList(),
    localOnly: Boolean = false,
    limit: Int = 9,
): List<Song> {
    if (limit <= 0) return emptyList()
    val allowed: (Song) -> Boolean = { song ->
        song.videoId.isNotBlank() && (!localOnly || song.isDirectFilePlayback)
    }
    val catalog = LinkedHashMap<String, Song>()
    for (source in listOf(topPlayed, recentSongs, localSongs)) {
        for (song in source) {
            if (allowed(song)) {
                catalog.putIfAbsent(song.videoId, song)
            }
        }
    }
    val visiblePinnedCount = pinned.count { pin ->
        allowed(catalog[pin.videoId] ?: pin.toSong())
    }
    // Always show every pin eligible in the current mode so no stored pin is ever hidden and un-unpinnable.
    val effectiveLimit = maxOf(limit, visiblePinnedCount)
    val result = ArrayList<Song>(effectiveLimit)
    val seenIds = HashSet<String>(effectiveLimit * 2)
    val seenSignatures = HashSet<String>(effectiveLimit * 2)

    fun tryAdd(song: Song, dedupBySignature: Boolean, cap: Int): Boolean {
        if (result.size >= cap) return false
        if (!allowed(song)) return false
        if (!seenIds.add(song.videoId)) return false
        val sig = "${song.title.trim().lowercase()}|${song.artist.trim().lowercase()}"
        if (dedupBySignature && song.title.isNotBlank() && sig in seenSignatures) return false
        if (song.title.isNotBlank()) seenSignatures.add(sig)
        result.add(song)
        return true
    }

    for (pin in pinned) {
        val resolved = catalog[pin.videoId] ?: pin.toSong()
        // Dedup pins by videoId only so an online pin and a local copy pin never hide each other.
        tryAdd(resolved, dedupBySignature = false, cap = effectiveLimit)
        if (result.size >= effectiveLimit) return result
    }
    for (song in topPlayed) {
        tryAdd(song, dedupBySignature = true, cap = limit)
        if (result.size >= limit) return result
    }
    for (song in recentSongs) {
        tryAdd(song, dedupBySignature = true, cap = limit)
        if (result.size >= limit) return result
    }
    for (song in localSongs) {
        tryAdd(song, dedupBySignature = true, cap = limit)
        if (result.size >= limit) return result
    }
    return result
}
