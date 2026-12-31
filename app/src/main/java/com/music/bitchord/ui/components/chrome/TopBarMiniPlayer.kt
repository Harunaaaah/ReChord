package com.music.bitchord.ui.components.chrome

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.PlaybackPosition
import com.music.bitchord.ui.components.ExplicitSongTitle
import com.music.bitchord.ui.components.FadingLine
import com.music.bitchord.ui.components.optimizedHazeEffect
import com.music.bitchord.ui.components.thumbnailBorder
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.icons.rounded.Pause
import com.music.bitchord.ui.player.AndroidMusicVideo
import com.music.bitchord.ui.player.controls.PlayerDock
import com.music.bitchord.ui.player.controls.PlayerPlayPauseGlyph
import com.music.bitchord.ui.player.controls.rememberPlayerPlayPauseMotion
import com.music.bitchord.ui.player.controls.rememberPlayerSkipMotion
import com.music.bitchord.ui.theme.LocalAccentStyle
import com.music.bitchord.ui.theme.LocalReChordAccent
import com.music.bitchord.ui.theme.LocalReChordGradient
import com.music.bitchord.ui.theme.reChordAccentOr
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials

private val TOP_MINI_ART_SIZE = 30.dp
private val TOP_MINI_ART_CORNER = 7.dp
private val TOP_MINI_GLYPH_SLOT = 34.dp
private val TOP_MINI_PLAY_GLYPH_SIZE = 24.dp
private val TOP_MINI_SPINNER_SIZE = 16.dp

/**
 * Compact [TOP_CONTROL_SIZE] (`44 dp`) horizontal glass MiniPlayer pill docked in [FrostedTopBar]'s
 * center slot when landscape chrome moves navigation tabs to [LandscapeNavRail].
 *
 * Keeps full [PlayerDock] artwork flight (opening & minimizing Now Playing straight into this pill
 * across all 5 player skins), ambient artwork tint, play/pause & skip motion, horizontal swipe to
 * skip, and responsive width tiers so it never collides with Search or Detail top-bar actions.
 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
internal fun TopBarMiniPlayer(
    song: Song,
    isPlaying: Boolean,
    isLoading: Boolean,
    hazeState: HazeState,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onExpand: () -> Unit,
    controlsLocked: Boolean = false,
    onBlockedControl: () -> Unit = {},
    dock: PlayerDock? = null,
    animationsActive: Boolean = true,
    modifier: Modifier = Modifier,
    autoMixArtwork: (@Composable (String?, Modifier) -> Unit)? = null,
    position: PlaybackPosition? = null,
    durationMs: Long = 0L,
) {
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val useLiquidGlass = LocalLiquidGlassEnabled.current && isGlassSupported()
    val haptics = rememberHaptics()
    val nextMotion = rememberPlayerSkipMotion(active = animationsActive, reduceMotion = reduceAnimation)
    val playPauseMotion = rememberPlayerPlayPauseMotion(
        isPlaying = isPlaying,
        active = animationsActive && !isLoading,
        reduceMotion = reduceAnimation,
    )
    val coverTint = rememberMiniPlayerCoverTint(
        song = song,
        isGlass = useLiquidGlass && !reduceDynamicBlur,
        reduceAnimation = reduceAnimation,
    )
    val accentStyle = LocalAccentStyle.current
    val accent = reChordAccentOr(MaterialTheme.colorScheme.primary)
    val gradient = LocalReChordGradient.current
    val hairlineColors = if (accentStyle == AccentStyle.MONOCHROME) emptyList() else gradient

    val baseContentColor = if (useLiquidGlass && !reduceDynamicBlur) {
        glassContentColor()
    } else {
        MaterialTheme.colorScheme.onBackground
    }
    val secondaryContentColor = if (useLiquidGlass && !reduceDynamicBlur) {
        baseContentColor.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val titleColor = if (isPlaying && accentStyle != AccentStyle.MONOCHROME && !(useLiquidGlass && !reduceDynamicBlur)) {
        accent
    } else {
        baseContentColor
    }
    val shape = RoundedCornerShape(percent = 50)

    BoxWithConstraints(modifier = modifier) {
        val showText = maxWidth >= 140.dp
        val showNext = maxWidth >= 224.dp
        val showsPicture = song.isVideo &&
            com.music.bitchord.ui.player.PlayerPlatform.host.showsMusicVideoPicture(song.videoId)

        Box(
            modifier = Modifier
                .height(TOP_CONTROL_SIZE)
                .then(
                    if (reduceAnimation) {
                        Modifier
                    } else {
                        Modifier.animateContentSize(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                        )
                    },
                )
                // Horizontal swipe skips tracks; pull is null so top-edge touches never fight Android's shade.
                .miniPlayerGestures(
                    pull = null,
                    onNext = {
                        haptics.play(Haptic.SkipNext)
                        onNext()
                    },
                    onPrevious = {
                        haptics.play(Haptic.SkipPrevious)
                        onPrevious()
                    },
                    locked = controlsLocked,
                    onBlocked = onBlockedControl,
                )
                .clip(shape)
                .then(
                    when {
                        reduceDynamicBlur -> Modifier.background(MaterialTheme.colorScheme.surface)
                        useLiquidGlass -> Modifier.liquidGlass(shape)
                        else -> Modifier.optimizedHazeEffect(
                            state = hazeState,
                            style = HazeMaterials.thin(MaterialTheme.colorScheme.surface),
                        )
                    },
                )
                .then(if (coverTint != Color.Transparent) Modifier.background(coverTint) else Modifier)
                .border(
                    GLASS_EDGE_WIDTH,
                    resolveGlassEdgeColor(
                        accent = LocalReChordAccent.current,
                        accentStyle = accentStyle,
                        isDark = MaterialTheme.colorScheme.surface.luminance() <= 0.5f,
                    ),
                    shape,
                )
                .miniPlayerProgressHairline(
                    position = position,
                    durationMs = durationMs,
                    accentColors = hairlineColors,
                    fallbackColor = accent,
                    trackColor = baseContentColor.copy(alpha = 0.14f),
                )
                .clickable(onClick = onExpand),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides TOP_MINI_GLYPH_SLOT) {
            Row(
                modifier = Modifier.padding(
                    start = 7.dp,
                    end = if (showNext) 6.dp else 7.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(TOP_MINI_ART_SIZE)
                        .playerDockArt(dock, TOP_MINI_ART_CORNER)
                        .clip(RoundedCornerShape(TOP_MINI_ART_CORNER))
                        .thumbnailBorder(RoundedCornerShape(TOP_MINI_ART_CORNER))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    MiniPlayerArtwork(song, autoMixArtwork, dock = dock)
                    if (showsPicture) {
                        AndroidMusicVideo(
                            videoId = song.videoId,
                            fit = false,
                            onRenderedChanged = {},
                            modifier = Modifier.fillMaxSize(),
                            priority = 0,
                        )
                    }
                }
                if (showText) {
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f, fill = true)) {
                        ExplicitSongTitle(
                            song = song,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 13.sp,
                                lineHeight = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = titleColor,
                            badgeColor = secondaryContentColor,
                            fadeOverflow = true,
                        )
                        FadingLine(
                            text = song.artist,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                            ),
                            color = secondaryContentColor,
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                } else {
                    Spacer(Modifier.width(4.dp))
                }
                if (isLoading) {
                    Box(Modifier.size(TOP_MINI_GLYPH_SLOT), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            color = baseContentColor,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(TOP_MINI_SPINNER_SIZE),
                        )
                    }
                } else {
                    IconButton(
                        onClick = {
                            haptics.play(if (isPlaying) Haptic.Pause else Haptic.Resume)
                            playPauseMotion.onTap()
                            onPlayPause()
                        },
                        modifier = Modifier.size(TOP_MINI_GLYPH_SLOT),
                    ) {
                        PlayerPlayPauseGlyph(
                            motion = playPauseMotion,
                            play = Icons.Rounded.PlayArrow,
                            pause = Icons.Rounded.Pause,
                            playPainter = rememberVectorPainter(Icons.Rounded.PlayArrow),
                            pausePainter = rememberVectorPainter(Icons.Rounded.Pause),
                            contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.play),
                            tint = baseContentColor,
                            modifier = Modifier.size(TOP_MINI_PLAY_GLYPH_SIZE),
                        )
                    }
                }
                if (showNext) {
                    IconButton(
                        onClick = {
                            haptics.play(Haptic.SkipNext)
                            nextMotion.onTap()
                            onNext()
                        },
                        enabled = !controlsLocked,
                        modifier = Modifier.size(TOP_MINI_GLYPH_SLOT),
                    ) {
                        MiniPlayerNextGlyph(
                            motion = nextMotion,
                            tint = baseContentColor.copy(alpha = if (controlsLocked) 0.3f else 1f),
                        )
                    }
                }
            }
            }
        }
    }
}
