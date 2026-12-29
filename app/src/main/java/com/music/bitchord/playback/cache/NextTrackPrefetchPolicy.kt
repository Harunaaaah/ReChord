package com.music.bitchord.playback.cache

/**
 * Pure decision rules for the pre-end next-track stream URL and cover-art prefetch window.
 *
 * Kept pure (no Android/Media3 calls) so every edge case — offline mode, metered networks,
 * low-RAM memory pressure, short tracks, and AutoMix deduplication — is unit-tested on JVM.
 */
internal object NextTrackPrefetchPolicy {
    /** Default pre-end prefetch lead window (~18 seconds before current track finishes). */
    const val DEFAULT_LEAD_MS = 18_000L

    /** Do not trigger inside the final second (transition is already imminent/in-flight). */
    const val MIN_REMAINING_MS = 1_000L

    /** Minimum track duration where the full [DEFAULT_LEAD_MS] window applies. */
    const val FULL_WINDOW_MIN_DURATION_MS = 25_000L

    /** Shortest track worth pre-warming on a scaled pre-end window. */
    const val SHORT_TRACK_MIN_DURATION_MS = 10_000L

    /**
     * Returns true when playback has entered the pre-end prefetch window for the current track.
     */
    fun isInPreEndWindow(
        positionMs: Long,
        durationMs: Long,
        leadMs: Long = DEFAULT_LEAD_MS,
    ): Boolean {
        if (durationMs < SHORT_TRACK_MIN_DURATION_MS || positionMs < 0L || leadMs <= MIN_REMAINING_MS) {
            return false
        }
        val remainingMs = durationMs - positionMs
        if (remainingMs < MIN_REMAINING_MS) return false
        val effectiveLeadMs = if (durationMs >= FULL_WINDOW_MIN_DURATION_MS) {
            leadMs
        } else {
            (durationMs * 0.4).toLong().coerceAtLeast(MIN_REMAINING_MS + 1L)
        }
        return remainingMs <= effectiveLeadMs
    }

    /**
     * Whether to warm the next track's stream URL when entering the pre-end window.
     */
    fun shouldPrefetchStreamUrl(
        isOffline: Boolean,
        isDirectFile: Boolean,
        needsVideoConversion: Boolean,
        alreadyWarmedForId: Boolean,
    ): Boolean = !isOffline && !isDirectFile && !needsVideoConversion && !alreadyWarmedForId

    /**
     * Whether to pre-warm the next track's cover art into Coil's cache before the track switch.
     *
     * Skips remote HTTP fetches when offline, on a metered cellular connection, under memory
     * pressure, or when AutoMix has already armed cover artwork for the exact same track.
     */
    fun shouldPrefetchCoverArt(
        artworkUrl: String?,
        isOffline: Boolean,
        isMetered: Boolean,
        isUnderMemoryPressure: Boolean,
        isAutoMixArmedForSameTrack: Boolean,
        alreadyPrefetchedForId: Boolean,
    ): Boolean {
        val url = artworkUrl?.trim().orEmpty()
        if (url.isEmpty() || alreadyPrefetchedForId || isUnderMemoryPressure || isAutoMixArmedForSameTrack) {
            return false
        }
        val isRemoteNetwork = url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
        if (isRemoteNetwork && (isOffline || isMetered)) {
            return false
        }
        return true
    }
}
