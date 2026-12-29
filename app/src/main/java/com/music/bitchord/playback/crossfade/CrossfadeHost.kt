package com.music.bitchord.playback.crossfade

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.playback.loopmix.LoopMixPort
import com.music.bitchord.playback.loopmix.LoopRegion
import com.music.bitchord.playback.smart.MixWaveform
import com.music.bitchord.playback.smart.TrackAnalysis

/**
 * Typed host contract between [CrossfadeController] and its owning playback service,
 * replacing the 22-parameter lambda constructor wall with a cohesive interface.
 */
@UnstableApi
interface CrossfadeHost {
    /** The player backing the session right now. Moves at every [onHandoff]. */
    fun active(): ExoPlayer

    /** The idle player, which the next transition will load the incoming track onto. */
    fun standby(): ExoPlayer

    /** Moves the session onto [incoming] halfway through the blend. */
    fun onHandoff(outgoing: ExoPlayer, incoming: ExoPlayer)

    /** Stored Automix analysis for [item], or an empty [TrackAnalysis] when absent. */
    fun analysisFor(item: MediaItem): TrackAnalysis = TrackAnalysis()

    /** Queues background analysis for [item] with known [durationMs] (or 0 if unknown). */
    fun requestAnalysis(item: MediaItem, durationMs: Long) {}

    /** Filter processors riding each side of a transition. */
    val filters: TransitionFilters get() = TransitionFilters.None

    /** Whether background decode/inference for [item] is running right now. */
    fun analysisRunningFor(item: MediaItem): Boolean = false

    /** Announces the armed incoming track and optional following mediaId before rendering. */
    fun onArmIncoming(item: MediaItem, nextMediaId: String?) {}

    /** Announces the armed incoming track when AutoMix owns the overlap. */
    fun onArmAutoMixIncoming(item: MediaItem) {}

    /** Smooth headroom trim applied to both players during overlap (`1f` when idle). */
    fun onBlendHeadroom(gain: Float) {}

    /** True while a track version swap owns the active/standby player pair. */
    fun versionSwapActive(): Boolean = false

    /** Invoked after cleanup finishes and the controller returns to IDLE. */
    fun onSettled() {}

    /** Whether the incoming track's audio stream is ready to blend into. */
    fun nextStreamReady(item: MediaItem): Boolean = true

    /** Blocking 3-band waveform reader for the mix popup (called off the main thread). */
    fun mixWaveform(
        item: MediaItem,
        durationMs: Long,
        fromSeconds: Double,
        toSeconds: Double,
        bins: Int,
    ): MixWaveform.Bands? = null

    /** Returns the [LoopMixPort] attached to [player]'s sink, or null when unavailable. */
    fun loopPortOf(player: ExoPlayer): LoopMixPort? = null

    /** Blocking stereo PCM reader for a loop mix deck. */
    fun loopRegion(
        item: MediaItem,
        durationMs: Long,
        fromSeconds: Double,
        toSeconds: Double,
        sampleRate: Int,
    ): LoopRegion? = null

    /** Synced lyrics for vouching a loop instrumental, or null when unavailable. */
    suspend fun syncedLines(item: MediaItem, durationMs: Long): List<LyricLine>? = null

    /** Loudness-normalization gain applied to [mediaId]. */
    fun loudnessGain(mediaId: String): Float = 1f

    /** Playhead jump notification during a loop mix (`wrapped = true` on loop wrap). */
    fun onMixPositionJump(wrapped: Boolean) {}

    /** Whether Android would allow moving audio focus to a second player right now. */
    fun mayMoveFocus(): Boolean = true

    /** Live uncached check right before committing an audio-focus handover. */
    fun mayMoveFocusFresh(): Boolean = mayMoveFocus()

    /** Whether speed changes run through Media3's SonicAudioProcessor (non-float PCM16 route). */
    fun usesSonicSpeed(): Boolean = false
}
