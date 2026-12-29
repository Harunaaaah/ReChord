package com.music.bitchord.ui.player.layouts.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import coil3.compose.AsyncImagePainter
import com.music.bitchord.data.model.QueueEntryIdentity
import com.music.bitchord.ui.player.automix.ArtworkMesh
import com.music.bitchord.ui.player.automix.AutoMixAmbient
import com.music.bitchord.ui.player.automix.AutoMixAmbientMix
import com.music.bitchord.ui.player.automix.AutoMixArtworkGate
import com.music.bitchord.ui.player.automix.AutoMixCanvasTracks
import com.music.bitchord.ui.player.automix.AutoMixCoverFrames
import com.music.bitchord.ui.player.PlayerArtwork
import com.music.bitchord.ui.player.automix.rememberAmbientSnapKey
import com.music.bitchord.ui.player.automix.rememberAutoMixCover

/** What a layout needs to blend two songs' covers while AutoMix mixes them. */
internal data class AutoMixSkinBinding(
    val frames: AutoMixCoverFrames? = null,
    val onArtworkState: ((AsyncImagePainter.State) -> Unit)? = null,
    val ambientMix: AutoMixAmbientMix? = null,
    val ambientSeed: ArtworkMesh? = null,
    val ambientSnapKey: Any? = null,
    val coverEntry: QueueEntryIdentity? = null,
    val currentCoverModel: Any? = null,
    val canvasPair: AutoMixCanvasTracks? = null,
    val staticCanvasMix: Boolean = false,
    val freezeOutgoingCanvas: Boolean = false,
    val retiringCanvasUrl: String? = null,
    val retiringCanvasAlpha: (() -> Float)? = null,
    val onCanvasRendered: ((Boolean, Boolean) -> Unit)? = null,
)

internal val LocalAutoMixSkinBinding = compositionLocalOf<AutoMixSkinBinding?> { null }

@Composable
private fun rememberAutoMixSkinBinding(
    coverEntry: QueueEntryIdentity?,
    art: PlayerArtwork,
    artworkGate: AutoMixArtworkGate,
    ambient: AutoMixAmbient,
    canvasPair: AutoMixCanvasTracks?,
    staticCanvasMix: Boolean,
    freezeOutgoingCanvas: Boolean,
    retiringCanvasUrl: String?,
    retiringCanvasAlpha: (() -> Float)?,
    canvasRenderedState: MutableState<Boolean>?,
): AutoMixSkinBinding {
    val cover = rememberAutoMixCover(coverEntry, art, artworkGate)
    val frames = cover.framesFor(coverEntry, artworkGate)
    val ambientSeed = ambient.incoming?.mesh
    val ambientSnapKey = rememberAmbientSnapKey(ambient.snapKey(ambientSeed != null))
    val ambientMix = ambient.mixFor(targetReady = ambientSeed != null)
    val currentRetiringAlpha by rememberUpdatedState(retiringCanvasAlpha)
    val stableRetiringAlpha: () -> Float = remember { { currentRetiringAlpha?.invoke() ?: 0f } }
    // Keyed on (canvasPair, canvasRenderedState) so a disposed outgoing player always
    // writes false to its own clip's state and never clears a newly promoted clip.
    val onCanvasRendered: ((Boolean, Boolean) -> Unit)? = remember(canvasPair, canvasRenderedState) {
        if (canvasPair == null && canvasRenderedState == null) null
        else { standby, rendered ->
            if (standby) canvasPair?.reportIncoming(rendered)
            else {
                canvasRenderedState?.value = rendered
                canvasPair?.reportOutgoing(rendered)
            }
        }
    }
    return remember(
        frames, art, ambientMix, ambientSeed, ambientSnapKey, coverEntry,
        canvasPair, staticCanvasMix, freezeOutgoingCanvas, retiringCanvasUrl, onCanvasRendered,
    ) {
        AutoMixSkinBinding(
            frames = frames,
            onArtworkState = art::onState,
            ambientMix = ambientMix,
            ambientSeed = ambientSeed,
            ambientSnapKey = ambientSnapKey,
            coverEntry = coverEntry,
            canvasPair = canvasPair,
            staticCanvasMix = staticCanvasMix,
            freezeOutgoingCanvas = freezeOutgoingCanvas,
            retiringCanvasUrl = retiringCanvasUrl,
            retiringCanvasAlpha = stableRetiringAlpha,
            onCanvasRendered = onCanvasRendered,
        )
    }
}

/**
 * Gives the layout in [content] the covers, clips and background colours of a mix in progress, when it blends
 * them ([enabled]). Its arguments stay out of the player's own composable, which has no room for more.
 */
@Composable
internal fun LayoutAutoMixHost(
    enabled: Boolean,
    coverEntry: QueueEntryIdentity?,
    art: PlayerArtwork,
    artworkGate: AutoMixArtworkGate,
    ambient: AutoMixAmbient,
    canvasPair: AutoMixCanvasTracks? = null,
    staticCanvasMix: Boolean = false,
    freezeOutgoingCanvas: Boolean = false,
    retiringCanvasUrl: String? = null,
    retiringCanvasAlpha: (() -> Float)? = null,
    canvasRenderedState: MutableState<Boolean>? = null,
    content: @Composable () -> Unit,
) {
    val binding = if (enabled) {
        rememberAutoMixSkinBinding(
            coverEntry = coverEntry,
            art = art,
            artworkGate = artworkGate,
            ambient = ambient,
            canvasPair = canvasPair,
            staticCanvasMix = staticCanvasMix,
            freezeOutgoingCanvas = freezeOutgoingCanvas,
            retiringCanvasUrl = retiringCanvasUrl,
            retiringCanvasAlpha = retiringCanvasAlpha,
            canvasRenderedState = canvasRenderedState,
        )
    } else null
    CompositionLocalProvider(LocalAutoMixSkinBinding provides binding, content = content)
}
