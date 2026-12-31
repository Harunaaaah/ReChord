package com.music.bitchord.extension

import androidx.media3.common.Player
import com.music.bitchord.data.model.Song
import com.rechord.extension.PlaybackListener
import java.util.concurrent.CopyOnWriteArrayList

/** What the playback service tells extensions. With none listening each call is a look at an empty list. */
internal object PlaybackEvents {
    private class Listening(val id: String, val listener: PlaybackListener)

    private val listening = CopyOnWriteArrayList<Listening>()

    /** Where to find the player the session is on, set for as long as the service lives. */
    @Volatile var playerSource: (() -> Player?)? = null

    fun listen(id: String, listener: PlaybackListener): AutoCloseable {
        val entry = Listening(id, listener)
        listening += entry
        return AutoCloseable { listening -= entry }
    }

    fun songChanged(song: Song?) = tell { it.onSongChanged(song) }
    fun playingChanged(isPlaying: Boolean) = tell { it.onPlayingChanged(isPlaying) }
    fun listened(song: Song, playedMs: Long, finished: Boolean) = tell { it.onListened(song, playedMs, finished) }
    fun queueEnded() = tell { it.onQueueEnded() }

    /** An extension that throws is turned off here rather than taking the music down with it. */
    private inline fun tell(event: (PlaybackListener) -> Unit) {
        for (entry in listening) {
            try {
                event(entry.listener)
            } catch (failure: Throwable) {
                ExtensionManager.fault(entry.id, failure)
            }
        }
    }
}
