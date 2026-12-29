package com.music.bitchord.ui.player.layouts.common

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.music.bitchord.sharedui.resources.*
import com.music.bitchord.ui.player.ART_PX
import com.music.bitchord.ui.player.automix.AutoMixCover
import com.music.bitchord.ui.player.controls.LocalPlayerAccent
import com.music.bitchord.ui.player.controls.LocalPlayerDock
import com.music.bitchord.ui.player.PlayerSettings
import com.music.bitchord.ui.player.PreloadedCoverKeys
import com.music.bitchord.ui.player.automix.baseUnderCanvas
import com.music.bitchord.ui.player.playerCoverRequest
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun Modifier.openLayoutOnHold(
    action: (() -> Unit)?,
    maxStartY: () -> Float = { Float.POSITIVE_INFINITY },
): Modifier {
    if (action == null) return this
    val current by rememberUpdatedState(action)
    val latestMaxStartY by rememberUpdatedState(maxStartY)
    val label = stringResource(Res.string.now_playing_layout)
    return semantics {
        onLongClick(label) { current(); true }
    }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (down.position.y > latestMaxStartY()) return@awaitEachGesture
            val held = awaitLongPressOrCancellation(down.id)
            if (held != null) {
                held.consume()
                current()
            }
        }
    }
}

@Composable
internal fun LayoutArtwork(
    artwork: Any?,
    modifier: Modifier,
    placeholder: Painter? = null,
    trackId: String? = null,
    allowAutoMix: Boolean = true,
) {
    val skinBinding = if (allowAutoMix) LocalAutoMixSkinBinding.current else null
    val isCurrentCover = skinBinding != null && artwork != null &&
        (skinBinding.currentCoverModel == null || artwork === skinBinding.currentCoverModel)
    val autoMixFrames = if (isCurrentCover) skinBinding?.frames.baseUnderCanvas(skinBinding?.canvasPair) else null
    val stateCallback = if (isCurrentCover) skinBinding?.onArtworkState else null
    if (autoMixFrames != null) {
        val reduceDynamicBlur by PlayerSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
        AutoMixCover(
            frames = autoMixFrames,
            modifier = modifier,
            blur = !reduceDynamicBlur,
            fallback = { fallbackMod ->
                LayoutArtworkStatic(
                    artwork = artwork,
                    modifier = fallbackMod,
                    placeholder = placeholder,
                    trackId = trackId,
                    onArtworkState = stateCallback,
                )
            },
        )
        return
    }
    LayoutArtworkStatic(
        artwork = artwork,
        modifier = modifier,
        placeholder = placeholder,
        trackId = trackId,
        onArtworkState = stateCallback,
    )
}

@Composable
private fun LayoutArtworkStatic(
    artwork: Any?,
    modifier: Modifier,
    placeholder: Painter? = null,
    trackId: String? = null,
    onArtworkState: ((AsyncImagePainter.State) -> Unit)? = null,
) {
    val accent = LocalPlayerAccent.current
    val context = coil3.compose.LocalPlatformContext.current
    val dock = LocalPlayerDock.current
    val model = remember(artwork, context) {
        if (artwork is String) playerCoverRequest(context, artwork, ART_PX).build() else artwork
    }
    Box(modifier.background(Brush.linearGradient(listOf(lerp(Color(0xFF242332), accent, 0.46f), Color(0xFF292023))))) {
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                placeholder = placeholder,
                contentScale = ContentScale.Crop,
                onLoading = { state -> onArtworkState?.invoke(state) },
                onError = { state -> onArtworkState?.invoke(state) },
                onSuccess = { state ->
                    onArtworkState?.invoke(state)
                    if (trackId != null) dock?.reportFullImage(trackId, state.painter)
                    val req = state.result.request
                    val dataUrl = req.data as? String
                    val px = req.memoryCacheKeyExtras[com.music.bitchord.data.model.PLAYER_ART_MEMORY_CACHE_KEY_EXTRA]?.toIntOrNull()
                    if (dataUrl != null && px != null) {
                        PreloadedCoverKeys.record(dataUrl, px, state.result.memoryCacheKey)
                    }
                },
            )
        }
    }
}
