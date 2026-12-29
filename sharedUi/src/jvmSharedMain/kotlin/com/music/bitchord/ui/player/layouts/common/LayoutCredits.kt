package com.music.bitchord.ui.player.layouts.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.player.controls.ArtistCreditsMarquee
import com.music.bitchord.ui.player.controls.AutoMixMetadataCrossfade
import com.music.bitchord.ui.player.controls.LocalPlayerAccent
import com.music.bitchord.ui.player.controls.MarqueeText
import com.music.bitchord.ui.player.controls.PlaybackOriginCaption
import com.music.bitchord.ui.player.panels.artistCredits
import com.music.bitchord.ui.player.controls.opensPage
import com.music.bitchord.ui.player.controls.rememberAutoMixTransitionActive

/** The title and artist of [song]. With [blendSongs] they cross over to the next song's while AutoMix mixes. */
@Composable
internal fun LayoutCredits(
    song: Song,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String?, String) -> Unit,
    blendSongs: Boolean = false,
) {
    val credits: @Composable (Song) -> Unit = { shownSong ->
        Column {
            MarqueeText(
                text = shownSong.title.orEmpty(),
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = LocalPlayerAccent.current,
                enabled = true,
                modifier = Modifier.opensPage(shownSong.albumId, onOpenAlbum),
            )
            ArtistCreditsMarquee(
                text = shownSong.artist,
                credits = remember(shownSong.artist, shownSong.artists, shownSong.artistId) {
                    artistCredits(shownSong.artist, shownSong.artists, shownSong.artistId)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = LocalPlayerAccent.current.copy(alpha = 0.74f),
                enabled = true,
                onOpenArtist = onOpenArtist,
            )
        }
    }
    if (blendSongs) {
        val autoMixActive = rememberAutoMixTransitionActive()
        AutoMixMetadataCrossfade(song = song, smooth = autoMixActive, content = credits)
    } else {
        credits(song)
    }
}

/** Where the song is being played from, when there is somewhere to name. */
@Composable
internal fun PlaybackOrigin(args: LayoutPlayerArgs) {
    val origin = args.playbackOrigin ?: return
    PlaybackOriginCaption(origin, args.onOpenPlaybackOrigin, TextAlign.Start, PaddingValues(0.dp))
}
