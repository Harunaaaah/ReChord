package com.rechord.extension

import androidx.compose.runtime.Composable
import com.music.bitchord.data.model.Song

/** A part of ReChord's screen an extension can add to, change, replace or leave out. */
enum class UiSlot {
    /** Everything the app draws. It is drawn afresh as the first extension here is turned on, or the last one off. */
    APP,

    /** The top of Home, above its first card. Empty in ReChord itself. */
    HOME_TOP,

    /** The player's seek bar with its times. Shared by every player layout, like the three below. */
    PLAYER_SCRUBBER,

    /** Previous, play and next. */
    PLAYER_TRANSPORT,
    PLAYER_VOLUME,

    /** Lyrics, output and queue, at the bottom of the player. */
    PLAYER_ACTIONS,

    /**
     * The tabs and the mini player above them. These reach the screen's edge, so add things above the original.
     * Not drawn on a phone on its side or a wide tablet: the tabs are down the left there, and the mini player is in the top bar.
     */
    BOTTOM_BAR,

    /** The rows of a song's menu. [SlotScope.song] is the song. */
    SONG_MENU,

    /** The main Settings page, under its categories. Empty in ReChord itself. */
    SETTINGS,
}

/** What the content of a [UiSlot] has to work with. */
interface SlotScope {
    /** The song this is about, where the slot has one. */
    val song: Song?

    /** Closes what the slot is in, where it can be closed: a menu. */
    fun dismiss()

    /** What would be here without this extension. Leaving it out replaces it. */
    @Composable
    fun Original()
}
