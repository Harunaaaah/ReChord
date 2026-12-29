@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.music.bitchord.playback
import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.widget.Toast
import android.os.Bundle
import android.os.SystemClock
import com.music.bitchord.data.AppDiagnostics
import android.util.Log
import android.util.LruCache
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DataSpec
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.music.bitchord.playback.cast.CastController
import com.music.bitchord.playback.cast.CastPlayback
import com.music.bitchord.playback.cast.Speakers
import com.music.bitchord.playback.cast.CastStream
import com.music.bitchord.playback.dsd.DsdExtractorsFactory
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.output.OutputErrorRecoverer
import com.music.bitchord.playback.output.PlayerOutputErrorHost
import com.music.bitchord.playback.output.RecoveryWakeLease
import com.music.bitchord.playback.output.OutputCoordinator
import com.music.bitchord.playback.output.MeasuredStream
import com.music.bitchord.playback.output.OutputRouter
import com.music.bitchord.playback.output.BackgroundFocusGate
import com.music.bitchord.playback.output.BluetoothLossGuard
import com.music.bitchord.playback.output.OutputTriggers
import com.music.bitchord.playback.output.PlayerRebuilder
import com.music.bitchord.playback.output.RebuildAudioFocusBridge
import com.music.bitchord.playback.recovery.checkDirectManifestReopen
import com.music.bitchord.playback.audio.bitperfect.DacVolume
import com.music.bitchord.playback.audio.bluetooth.BluetoothAudioTracker
import com.music.bitchord.MainActivity
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.R
import com.music.bitchord.data.playlists.OfflinePlaylists
import com.music.bitchord.data.canvas.CanvasRepository
import com.music.bitchord.data.lyrics.EmbeddedLyrics
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricsRepository
import com.music.bitchord.data.lyrics.LyricsSource
import com.music.bitchord.data.lyrics.lyricsArtist
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.download.Downloads
import com.music.bitchord.data.Http
import com.music.bitchord.auth.SignedIn
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.innertube.PlaybackTracker
import com.music.bitchord.data.stats.ListeningRecorder
import com.music.bitchord.data.innertube.PlayerClient
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.remote.RemoteArtworkStore
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.data.settings.permits
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.playback.queue.clearBoundedContext
import com.music.bitchord.ui.player.automix.discardBlockedAutoMixAmbient
import com.music.bitchord.ui.player.automix.prefetchAutoMixArtwork
import com.music.bitchord.widget.MediaWidget
import com.music.bitchord.widget.MediaWidgetSnapshot
import com.music.bitchord.wear.WearBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import java.util.Locale
import com.music.bitchord.playback.session.SessionPlayer
import com.music.bitchord.playback.recovery.PermanentAwareLoadErrorPolicy
import com.music.bitchord.playback.resolve.measure
import com.music.bitchord.playback.presence.ScrobblePresence
import com.music.bitchord.playback.lyrics.SessionLyrics
import com.music.bitchord.playback.library.AutoBrowseCatalog
import com.music.bitchord.playback.audio.SessionDsp
import com.music.bitchord.playback.session.AudioEffectSessionAdvertiser
import com.music.bitchord.playback.resolve.PlaybackStreamResolver
import com.music.bitchord.playback.diagnostics.NerdStatsPublisher
import com.music.bitchord.playback.diagnostics.PlaybackDiagnostics
import com.music.bitchord.playback.diagnostics.PlaybackMemoryReport
import com.music.bitchord.playback.cache.ReadAheadController
import com.music.bitchord.playback.progress.ProgressReporter
import com.music.bitchord.playback.queue.SessionQueue
import com.music.bitchord.playback.queue.saveQueueSnapshot
import com.music.bitchord.playback.queue.saveQueueSnapshotImmediately
import com.music.bitchord.playback.queue.savePlaybackState
import com.music.bitchord.playback.queue.startInitialRestore
import com.music.bitchord.playback.queue.invalidateQueueUndo
import com.music.bitchord.playback.queue.checkQueueUndoValidity
import com.music.bitchord.playback.queue.isQueueUndoRestoring
import com.music.bitchord.playback.queue.toggleShuffleFromSession
import com.music.bitchord.playback.queue.applyDeferredBoundedQueueEdit
import com.music.bitchord.playback.queue.refreshBoundedUpcomingIfActive
import com.music.bitchord.playback.queue.resetAutoplayRadio
import com.music.bitchord.playback.queue.scheduleBoundedContextTopUp
import com.music.bitchord.playback.queue.rebuildBoundedContextAfterParty
import com.music.bitchord.playback.queue.loadAutoplayForCurrentTrack
import com.music.bitchord.playback.queue.observeAppModeForLocalOnly
import com.music.bitchord.playback.queue.refreshAutoplayIfQueueEmpty
import com.music.bitchord.playback.queue.autoplayEnabled
import com.music.bitchord.playback.cast.RemoteSpeaker
import com.music.bitchord.playback.library.LibraryCallback
import com.music.bitchord.playback.library.MEDIA_RECENTS_ID
import com.music.bitchord.playback.library.MEDIA_PLAYLISTS_ID
import com.music.bitchord.playback.library.MEDIA_QUICK_PICKS_ID
import com.music.bitchord.playback.library.MEDIA_LIKED_ID
import com.music.bitchord.playback.library.MEDIA_MORE_ID
import com.music.bitchord.playback.upgrade.QualityUpgradeController
import com.music.bitchord.playback.upgrade.QualityUpgradeControllerHost
import com.music.bitchord.playback.version.VersionSwapController
import com.music.bitchord.playback.version.VersionSwapControllerHost
import com.music.bitchord.playback.recovery.PlaybackErrorRecovery
import com.music.bitchord.playback.recovery.PlaybackErrorRecoveryHost
import com.music.bitchord.playback.player.PlayerFactory
import com.music.bitchord.playback.player.PlayerFactoryHost
import com.music.bitchord.playback.player.TrackChangeDispatcher
import com.music.bitchord.playback.player.TrackChangeDispatcherHost
import com.music.bitchord.playback.session.SessionButtons
import com.music.bitchord.playback.session.SessionButtonsHost
import com.music.bitchord.playback.output.AudioOutputStatus
import com.music.bitchord.playback.queue.QueueCoordinator

/**
 * Everything the service books against the player it is currently on.
 *
 * A field rather than an anonymous object registered once, because the
 * session moves between two players at every crossfade — see [adoptPlayer]
 * — and this has to move with it. It is attached to exactly one player at a
 * time: the one [player] names.
 */

internal fun PlaybackService.buildPlaybackListener(): Player.Listener = object : Player.Listener {
    override fun onEvents(player: Player, events: Player.Events) {
        val activePlayer = this@buildPlaybackListener.player ?: return
        if (player === activePlayer) effectSession.update(activePlayer)
        if (player === activePlayer) {
            queue.queueUndoMutationSettled?.complete(Unit)
            queue.queueUndoRestoreBatch?.takeIf { it.matches(activePlayer) }?.settled?.complete(Unit)
        }
        queue.checkQueueUndoValidity()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        // The player this fired on, which is by definition the one the
        // session is currently pointed at.
        val exoPlayer = player ?: return
        // The only number that describes what a listener actually
        // waits through. Every other timing in this app measures one
        // leg of getting a track started — a resolve, a client walk, an
        // extraction — and a leg being fast has repeatedly turned out
        // to say nothing about whether sound arrived quickly, because
        // the legs that were measured were the ones running in the
        // background for tracks nobody was waiting on.
        if (isPlaying) {
            trackSelectedAt?.let {
                TrackLog.d(
                    "BitChord",
                    "TIMING first audio: ${SystemClock.elapsedRealtime() - it}ms since track selected",
                    about = exoPlayer.currentMediaItem?.mediaId,
                )
                trackSelectedAt = null
            }
            // Sound is out of the speaker, so whatever happens to this track
            // from here is a failure mid-song. Also the one thing that can
            // say the queue is not simply unplayable end to end.
            audibleMediaId = exoPlayer.currentMediaItem?.mediaId
            consecutiveErrorSkips = 0
        }
        if (isPlaying) tracks.registerCurrentPlay()
        // Nothing to read ahead for while paused, and a pause is often
        // the last thing that happens before the process goes idle.
        if (isPlaying) readAhead.prefetchAround(exoPlayer) else readAhead.cancelPrefetch()
        if (isPlaying) upgrade.lookForBetterCopy(exoPlayer)
        queue.savePlaybackState(exoPlayer)
        // Not strictly needed for the glyph — onPlayWhenReadyChanged has
        // already flipped that — but this is where hasNext/hasPrevious and
        // the artwork are known to be settled.
        refreshWidgetState()

        // The listening record has to be told a pause happened, not merely
        // stop being told about play: its sampler measures the gap between
        // ticks, and an unclosed one across a pause is an afternoon on the
        // lock screen arriving as an afternoon of listening.
        if (!isPlaying) ListeningRecorder.onStopped()

        presence.onPlayingChanged(isPlaying, exoPlayer)
        com.music.bitchord.data.local.LocalArtwork.playbackActive = isPlaying
        if (isPlaying) lyrics.start() else lyrics.stop()
    }

    /**
     * The one callback the home-screen widget can be driven from.
     *
     * `onIsPlayingChanged` is too late by seconds: this app resolves a
     * stream before it can buffer one, and for a YouTube track that means a
     * NewPipe extraction, all of which happens with `isPlaying` still false.
     * A widget keyed on that answers a tap on play by leaving the play glyph
     * exactly where it was — the control reads as broken, and the obvious
     * response is to tap it again. `playWhenReady` flips on the command, not
     * on the audio, which is what the media notification shows too.
     */
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        // The audio controller may use an end-of-item hold to hand off late.
        if (!playWhenReady && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
            crossfade?.cancelAutoMixVisual()
        }
        // Something started the phone's own player while a receiver is the
        // speaker — an internal path, since the session player's door
        // already sends a listener's play to the receiver. The phone goes
        // quiet again and the receiver is asked instead.
        if (playWhenReady) player?.let(speakers::onLocalStartedPlaying)
        refreshWidgetState(playing = playWhenReady)
        // The only place the *reason* can be read. A party has to tell a
        // pause the listener asked for from one another app imposed, and
        // [Player] does not keep the answer around to be asked later.
        partySync?.onPlayWhenReadyChanged(playWhenReady, reason)
        BitPerfectOutput.focus.onPlayWhenReady(playWhenReady, reason)
        if (!playWhenReady) recoveryWake.release()
    }

    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
        BitPerfectOutput.focus.onSuppression(playbackSuppressionReason)
    }

    /**
     * A seek is the one change to a playing track that no other callback
     * reports, and the only one Discord cannot work out for itself: its bar
     * is drawn from two absolute instants, so moving the playhead without
     * sending new ones leaves the profile counting down from where the
     * listener no longer is.
     */
    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        val exoPlayer = player ?: return
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            queue.invalidateQueueUndo()
            presence.pushIfPlaying(exoPlayer)
            lyrics.update()
            // The watch extrapolates its progress ring from the last
            // position it was given, the same way Discord does.
            WearBridge.republish(this@buildPlaybackListener, exoPlayer)
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (isApplyingInitialRestore) return
        queue.invalidateQueueUndo()
        // The player this fired on, which is by definition the one the
        // session is currently pointed at.
        val exoPlayer = player ?: return
        // A quality swap replaces the playing item, which Media3
        // reports here as a playlist change — indistinguishable, from
        // this callback's point of view, from the queue moving on. It
        // is not the queue moving on: it is the same song, at the same
        // position, from a better source. Letting the bookkeeping below
        // run for it scrobbled the track twice, wrote a second history
        // entry, resubmitted it to ListenBrainz and closed out its
        // play count mid-play — all of which happened, and all of which
        // are invisible until someone reads their listening history.
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
            mediaItem?.mediaId != null &&
            mediaItem.mediaId == swappingMediaId
        ) {
            swappingMediaId = null
            return
        }

        // A receiver, if it is the speaker, is put on whatever became
        // current — or it is the one that moved, and this is the phone
        // catching up, which [CastPlayback] tells apart by track.
        // A queue inverse loads the receiver explicitly with the saved clock/play state.
        // Do not let the ordinary transition path race it with a zero-position load.
        if (!queue.isQueueUndoRestoring(exoPlayer)) speakers.onLocalTransition(mediaItem, reason)

        // No crossfade case to allow for here any more. A blended advance
        // never reaches this callback — the incoming track starts as the
        // *first* item of the other player — so it is booked by
        // [adoptPlayer] instead, and what is left arriving here is only ever
        // ExoPlayer moving the queue on by itself, a repeat, or a skip.
        tracks.onTrackBecameCurrent(
            mediaItem,
            previousEnded = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
            reason = reason,
        )
        // Prune consumed USER_QUEUE entries when playback enters CONTEXT,
        // keeping the timeline clean and ensuring REPEAT_MODE_ALL loops only CONTEXT items.
        if (!queue.isQueueUndoRestoring(exoPlayer)) QueueCoordinator.consumePlayedUserQueue(exoPlayer)

        // The queue moving on by itself. Nobody pressed anything, but it
        // is still this device deciding what the party plays next, and no
        // other path reports it: an automatic advance never passes through
        // the session wrapper. A skip does pass through it, and is reported
        // there; publishing is debounced, so being told twice costs nothing.
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
            partySync?.onLocalIntent()
        }
        queue.autoplayLoadJob?.cancel()
        queue.autoplayLoadJob = null
        queue.autoplaySeed = null
        queue.loadAutoplayForCurrentTrack()
        lyrics.load()
        if (exoPlayer.isPlaying) lyrics.start()
        buttons.refreshCustomLayouts()
    }

    /**
     * A failed stream is not a failed track: nothing else in this
     * service ever calls [Player.prepare] again, so before this
     * existed a single read error left the player in `STATE_IDLE` for
     * good. The notification kept the song on it, the play button kept
     * being pressed, and nothing happened — which is exactly what a
     * broken app looks like from the outside.
     */
    override fun onPlayerError(error: PlaybackException) {
        recordPlaybackMemory("error")
        crossfade?.cancelAutoMixVisual()
        // The player this fired on, which is by definition the one the
        // session is currently pointed at.
        val exoPlayer = player ?: run {
            PlaybackErrorRecovery.recordFallbackDiagnostic(error)
            return
        }
        recovery.recoverFrom(error, exoPlayer)
    }

    // Nothing follows the last track, so there is no transition to
    // pause on — the queue simply runs out and the timer is spent.
    override fun onPlaybackStateChanged(state: Int) {
        BitPerfectOutput.focus.onPlaybackState(state)
        if (state == Player.STATE_IDLE) crossfade?.cancelAutoMixVisual()
        if (state == Player.STATE_READY || state == Player.STATE_ENDED) recoveryWake.release()
        // The player this fired on, which is by definition the one the
        // session is currently pointed at.
        val exoPlayer = player ?: return
        if (state == Player.STATE_ENDED) {
            if (SleepTimer.hasTrackStop) exoPlayer.pause()
            SleepTimer.cancel()
            // The queue ran dry, so no transition will ever close the last
            // track out. Without this its history entry keeps whatever
            // watchtime the 30-second sampler happened to have reported and
            // is never marked finished — so the one play most likely to be
            // a full, deliberate listen is the one recorded as abandoned.
            PlaybackTracker.onPlaybackFinished(lastPositionSeconds)
            lastPositionSeconds = 0
            presence.onQueueEnded(exoPlayer)
            // A missed/empty AutoPlay response can let the last queued
            // track finish before anything is appended. There will be no
            // item transition to run the ordinary refill path, so give the
            // still-enabled empty queue another chance here.
            queue.refreshAutoplayIfQueueEmpty()
        }
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        queue.invalidateQueueUndo()
        // Repeat can also be changed through the media session (headsets, widgets,
        // other controllers). Persist those changes, not just taps in Now Playing.
        // A listening party can impose its own mode; don't replace the local choice.
        if (!ListenTogether.state.value.inParty &&
            AppSettings.repeatMode.value != repeatMode
        ) {
            AppSettings.setRepeatMode(repeatMode)
        }
        speakers.onLocalRepeatChanged(repeatMode)
        player?.let { WearBridge.republish(this@buildPlaybackListener, it) }
        // Repeat-one makes the "next" track this one again.
        player?.let { dsp.followQueue(it) }
        // Repeat never hides, stashes, or blocks the AutoPlay queue: only
        // the AutoPlay toggle controls AutoPlay. When AutoPlay is OFF,
        // repeat-all materialises the bounded context's next cycle so
        // native repeat-all loops cleanly without wrapping into history,
        // and leaving repeat-all drops any materialized next-cycle rows.
        if (queue.boundedContextWindow != null) {
            if (repeatMode == Player.REPEAT_MODE_ALL &&
                !queue.autoplayEnabled(ListenTogether.state.value)
            ) {
                queue.scheduleBoundedContextTopUp()
            } else if (repeatMode != Player.REPEAT_MODE_ALL) {
                queue.refreshBoundedUpcomingIfActive()
            }
        }
        queue.loadAutoplayForCurrentTrack()
    }

    /**
     * AutoPlay appends to the queue after the transition that ran it
     * dry, so the track to read ahead for often only exists once the
     * timeline has changed.
     */
    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (isApplyingInitialRestore) return
        // The player this fired on, which is by definition the one the
        // session is currently pointed at.
        val exoPlayer = player ?: return
        queue.checkQueueUndoValidity()
        // Whether or not it is playing: a held video buffers until this answers.
        readAhead.convertVideosAround(exoPlayer)
        // Also when about to play: a joiner's queue arrives while it is still
        // starting, and the lookup is only useful ahead of time.
        if (exoPlayer.isPlaying ||
            (exoPlayer.playWhenReady && exoPlayer.playbackState != Player.STATE_IDLE &&
                exoPlayer.playbackState != Player.STATE_ENDED) ||
            // A joiner still starting up is waiting for the party's clock; a
            // paused party is not worth downloading for.
            (ListenTogether.state.value.inParty && exoPlayer.playbackState == Player.STATE_BUFFERING)
        ) {
            readAhead.prefetchAround(exoPlayer)
        }
        // A queue edit can change what follows gaplessly, and the loudness
        // stage switches to that track on its own at the boundary.
        dsp.followQueue(exoPlayer)
        if (exoPlayer.isPlaying) presence.onDurationAvailable(exoPlayer)
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
            crossfade?.checkAutoMixVisualTimeline(exoPlayer)
            speakers.onLocalQueueChanged()
            queue.saveQueueSnapshot(exoPlayer)
            buttons.refreshCustomLayouts()
            // Queue edits can remove AutoPlay's whole tail while leaving
            // its old seed memoized. Detect that state at its source and
            // make the current track eligible for a fresh load.
            queue.refreshAutoplayIfQueueEmpty()
        }
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        dsp.setupLoudness(player?.currentMediaItem?.mediaId)
    }
}


/** Registered alongside [playbackListener], and moved with it. */
internal fun PlaybackService.buildFormatListener(): AnalyticsListener = object : AnalyticsListener {
    override fun onAudioInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        // Taken off the event's own window rather than off the player,
        // so it names the track this format arrived for even if the
        // queue has moved on again since. See [audioFormatFor].
        nerdStats.audioFormatFor = eventTime.mediaId()
        // Ground truth for a real-device listening test: this is the
        // renderer's own Format, straight off the decoder with none of
        // the app's caching/upgrade logic in between, so it's the one
        // line that can prove a "hi-res" session never quietly slid
        // onto a lower-rate stream mid-track. `adb logcat -s DECODE:I`.
        val measured = format.measure()
        val khz = measured.sampleRateHz
            ?.let { "%.1fkHz".format(Locale.ROOT, it / 1000.0) } ?: "?kHz"
        val kbps = format.bitrate.takeIf { it > 0 }
            ?.let { "${it / 1000}kbps" } ?: "bitrate n/a"
        val depth = measured.bitDepth?.let { "${it}-bit" } ?: "?-bit"
        val channels = measured.channels?.let { "${it}ch" } ?: "?ch"
        TrackLog.i(
            "DECODE",
            "${nerdStats.audioFormatFor} <- ${format.sampleMimeType} $khz $kbps $depth $channels",
            about = nerdStats.audioFormatFor,
        )
        dsp.activeTrackIsDolbyAtmos = NerdStats.isDolbyAtmosMime(format.sampleMimeType)
        dsp.applySpatialAudioEnabled()
        nerdStats.publishNerdStats()
        AudioOutputStatus.onAudioInputFormat(nerdStats.audioFormatFor, decoderReuseEvaluation?.decoderName, decoderReuseEvaluation != null && decoderReuseEvaluation.result != DecoderReuseEvaluation.REUSE_RESULT_NO, measured.sampleRateHz, measured.channels)
        currentAudioInputFormat = format
        measuredOutputSource = nerdStats.audioFormatFor?.let { it to format }
        refreshRoute()
    }

    override fun onAudioDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        AudioOutputStatus.publishDecoder(decoderName, eventTime.mediaId())
        TrackLog.i(
            "AUDIO_OUT",
            "decoder=$decoderName initialized in ${initializationDurationMs}ms",
            about = eventTime.mediaId(),
        )
    }

    override fun onAudioTrackInitialized(
        eventTime: AnalyticsListener.EventTime,
        audioTrackConfig: AudioSink.AudioTrackConfig,
    ) {
        AudioOutputStatus.publishAudioTrack(
            encoding = audioTrackConfig.encoding,
            sampleRateHz = audioTrackConfig.sampleRate,
            bufferSize = audioTrackConfig.bufferSize,
            channelCount = Integer.bitCount(audioTrackConfig.channelConfig),
            mediaId = eventTime.mediaId(),
        )
        TrackLog.i(
            "AUDIO_OUT",
            "AudioTrack ${audioTrackConfig.sampleRate}Hz encoding=${audioTrackConfig.encoding}",
            about = eventTime.mediaId(),
        )
    }

}

/**
 * Which track an analytics event is about, taken off the event's own window.
 *
 * The player has moved on by the time some of these arrive — a format
 * change for the outgoing track lands after the transition — so its
 * `currentMediaItem` names the wrong one. The event carries the timeline it
 * was raised against, which does not.
 */
private fun AnalyticsListener.EventTime.mediaId(): String? = timeline
    .takeIf { windowIndex < it.windowCount }
    ?.getWindow(windowIndex, Timeline.Window())
    ?.mediaItem
    ?.mediaId

