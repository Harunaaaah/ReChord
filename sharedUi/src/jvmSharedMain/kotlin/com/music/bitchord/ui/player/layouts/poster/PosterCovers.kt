/*
 * Vinyl (black) and Poster skin concepts inspired by Mochy Music by @realidkroo
 * (https://github.com/realidkroo/Mochy-Music, GPL-3.0).
 * Licensed under the GNU General Public License v3.0 (see LICENSE and NOTICE).
 */
package com.music.bitchord.ui.player.layouts.poster

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.ui.player.automix.AutoMixIncomingStill
import com.music.bitchord.ui.player.CanvasArtworkPlayer
import com.music.bitchord.ui.player.CanvasContentMode
import com.music.bitchord.ui.player.automix.CanvasPresentationHost
import com.music.bitchord.ui.player.controls.LocalPlayerDock
import com.music.bitchord.ui.player.PlayerSettings
import com.music.bitchord.ui.player.layouts.common.AutoMixSkinBinding
import com.music.bitchord.ui.player.layouts.common.LayoutArtwork
import com.music.bitchord.ui.player.layouts.common.LayoutPlayerArgs
import com.music.bitchord.ui.player.layouts.common.LocalAutoMixSkinBinding
import com.music.bitchord.ui.player.layouts.common.swipeIdentity
import com.music.bitchord.ui.player.automix.outgoingArtworkTailAlpha

/** The covers in view: the song's own, and a neighbour's while a swipe brings it in. */
@Composable
internal fun PosterCovers(args: LayoutPlayerArgs, poster: PosterState, front: Boolean) {
    val song = args.song
    val tracks = remember(song, args.previousSong, args.nextSong) { args.tracks() }
    for ((slot, track) in tracks) {
        val current = slot == 0
        if (!current && !poster.showsNeighbors) continue
        key(track.swipeIdentity) {
            PosterCoverLayer(
                art = poster.covers.model(slot),
                trackId = if (current) song.videoId else null,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    translationX = (slot + poster.swipe.artworkOffset(song)) * size.width
                    if (current && front) alpha = poster.anchor.coverAlpha()
                },
            )
        }
    }
    if (front && !args.preview && !args.showingVideo && !args.reduceAnimation) {
        PosterCoverCanvasLayer(
            canvas = args.movingCover,
            isPlaying = args.isPlaying,
            binding = LocalAutoMixSkinBinding.current,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                translationX = poster.swipe.artworkOffset(song) * size.width
                alpha = poster.anchor.coverAlpha()
            },
        )
    }
}

@Composable
private fun PosterCoverLayer(
    art: Any?,
    trackId: String?,
    modifier: Modifier,
) {
    val skinBinding = if (trackId != null) LocalAutoMixSkinBinding.current else null
    val posterSlotBinding = skinBinding?.copy(currentCoverModel = art)
    Box(modifier) {
        CompositionLocalProvider(LocalAutoMixSkinBinding provides posterSlotBinding) {
            LayoutArtwork(art, Modifier.fillMaxSize(), trackId = trackId)
        }
    }
}

/** The song's animated cover, and the next song's while a mix brings it in. */
@Composable
private fun PosterCoverCanvasLayer(
    canvas: CanvasArtwork?,
    isPlaying: Boolean,
    binding: AutoMixSkinBinding?,
    modifier: Modifier = Modifier,
) {
    val pair = binding?.canvasPair
    val standbyClip = pair?.incomingClip
    if (canvas == null && standbyClip == null) return
    val reduceDynamicBlur by PlayerSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val dock = LocalPlayerDock.current
    val dockMoving by remember(dock) {
        derivedStateOf { dock != null && dock.openFraction() < 0.995f }
    }
    val staticCanvasMix = binding?.staticCanvasMix == true
    val freezeOutgoingCanvas = binding?.freezeOutgoingCanvas == true
    val retiringCanvasUrl = binding?.retiringCanvasUrl
    val retiringCanvasAlpha = binding?.retiringCanvasAlpha
    val frames = binding?.frames
    val onCanvasRendered = binding?.onCanvasRendered
    Box(modifier) {
        CanvasPresentationHost(canvas, standbyClip) { clip, standby ->
            CanvasArtworkPlayer(
                canvas = clip,
                isPlaying = isPlaying,
                contentMode = CanvasContentMode.CROP,
                pausedForTransition = (standby && pair?.started != true) ||
                    (!standby && freezeOutgoingCanvas) ||
                    (pair != null && dockMoving),
                presentationAlpha = {
                    if (standby) 1f
                    else if (staticCanvasMix) {
                        if (clip.url == retiringCanvasUrl) retiringCanvasAlpha?.invoke() ?: 0f else 0f
                    } else if (pair?.liveOutgoing == true && !pair.liveIncoming && frames?.incoming != null) {
                        outgoingArtworkTailAlpha(pair.reveal())
                    } else 1f
                },
                revealInstantly = standby,
                onRenderedChanged = { rendered -> onCanvasRendered?.invoke(standby, rendered) },
                nowPlaying = true,
                organicReveal = if (standby && pair != null) {
                    pair.standbyReveal(allowSpatialMask = !reduceDynamicBlur)
                } else null,
                modifier = Modifier.fillMaxSize(),
            )
        }
        val incomingStill = frames?.incoming
        if (pair != null && pair.liveOutgoing && !pair.liveIncoming && incomingStill != null) {
            AutoMixIncomingStill(
                result = incomingStill,
                eased = pair::reveal,
                generation = pair.generation,
                blur = !reduceDynamicBlur,
            )
        }
    }
}
