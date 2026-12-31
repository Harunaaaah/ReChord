package com.music.bitchord.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.music.bitchord.ui.components.glass.ReChordTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.chrome.LocalLiquidGlassEnabled
import com.music.bitchord.ui.components.chrome.glassContentColor
import com.music.bitchord.ui.components.chrome.isGlassSupported
import com.music.bitchord.ui.components.chrome.liquidGlass
import com.music.bitchord.ui.components.glass.rechordGlassBanner
import com.music.bitchord.ui.player.controls.playerBarSurface
import com.music.bitchord.ui.theme.reChordAccentOr
import dev.chrisbanes.haze.HazeState

/** A unique queue result, so repeating the same action restarts its lifetime. */
data class QueueActionNotice(
    val id: Int,
    val message: String,
)

/** Brief queue confirmation shown immediately above the mini player. */
@Composable
fun QueueActionNoticeHost(
    notice: QueueActionNotice?,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    hazeState: HazeState? = null,
) {
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()

    AnimatedContent(
        targetState = notice,
        transitionSpec = {
            if (reduceAnimation) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                (fadeIn() + slideInVertically { height -> height / 2 }) togetherWith
                    (fadeOut() + slideOutVertically { height -> height / 2 })
            }
        },
        contentKey = { it?.id },
        label = "queueActionNotice",
        modifier = modifier.fillMaxWidth(),
    ) { current ->
        if (current != null) {
            val noticeShape = RoundedCornerShape(16.dp)
            val scheme = MaterialTheme.colorScheme
            val accent = reChordAccentOr(scheme.primary)
            val useLiquidGlass = hazeState == null && LocalLiquidGlassEnabled.current && isGlassSupported()
            val textColor = when {
                hazeState != null -> Color.White.copy(alpha = 0.75f)
                useLiquidGlass -> glassContentColor()
                else -> scheme.onSurface
            }
            Surface(
                color = Color.Transparent,
                contentColor = textColor,
                shape = noticeShape,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp)
                    .then(
                        when {
                            hazeState != null -> Modifier.playerBarSurface(noticeShape, hazeState)
                            useLiquidGlass -> Modifier.liquidGlass(noticeShape)
                            else -> Modifier.rechordGlassBanner(noticeShape)
                        },
                    )
                    .semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = current.message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = textColor,
                        modifier = Modifier.weight(1f).padding(vertical = 16.dp),
                    )
                    if (actionLabel != null && onAction != null) {
                        ReChordTextButton(
                            text = actionLabel,
                            onClick = onAction,
                            contentColor = if (hazeState != null) Color.White else accent,
                        )
                    }
                }
            }
        }
    }
}
