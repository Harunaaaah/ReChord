package com.music.bitchord.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.bitchord.data.model.HEADER_ART_PX
import com.music.bitchord.data.model.TopPick
import com.music.bitchord.data.model.TopPickKind
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.pause
import com.music.bitchord.sharedui.resources.play
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.ShimmerBox
import com.music.bitchord.ui.components.contextClick
import com.music.bitchord.ui.components.glass.GlassSurfaceRole
import com.music.bitchord.ui.components.glass.rechordGlassArtworkOverlay
import com.music.bitchord.ui.components.glass.rememberGlassSurfaceSpec
import com.music.bitchord.ui.components.longPressMenuClickable
import com.music.bitchord.ui.effects.coloredArtworkShadow
import com.music.bitchord.ui.effects.tactileCardPress
import com.music.bitchord.ui.graphics.rememberCompactArtworkRequest
import com.music.bitchord.ui.icons.rounded.Pause
import com.music.bitchord.ui.player.automix.rememberArtworkSeedArgb
import com.music.bitchord.ui.theme.LocalReChordAccent
import com.music.bitchord.ui.theme.LocalReChordOnAccent
import org.jetbrains.compose.resources.stringResource

private val HeroSpotlightShape = RoundedCornerShape(20.dp)

/** Placeholder matching [HomeHeroSpotlightCard]'s height so FLOW and Speed Dial do not jump on load. */
internal fun androidx.compose.foundation.lazy.LazyListScope.heroSpotlightSkeleton() {
    item(key = "skeleton:home-hero-spotlight", contentType = "skeleton:home-hero-spotlight") {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PAGE_GUTTER)
                .padding(bottom = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            ShimmerBox(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .height(196.dp),
                shape = HeroSpotlightShape,
            )
        }
    }
}

/**
 * Full-width editorial Hero Spotlight card promoting the lead featured pick
 * (`featured.firstOrNull()`), positioned at the top of Home ahead of FLOW and
 * Speed Dial.
 *
 * - Uses `widthIn(max = 640.dp)` + `heightIn(min = 196.dp)` so it stays
 *   balanced on tablets/landscape while expanding cleanly at 1.3x–2.0x font scale.
 * - Paints a directional + vertical dark scrim guaranteeing WCAG-AA contrast
 *   for overlaid text in both Light and Dark themes, respecting RTL layout.
 * - Casts a cover-tinted glow via [coloredArtworkShadow] when colored shadows
 *   are enabled, and provides a `>= 48.dp` accent Play pill.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeHeroSpotlightCard(
    pick: TopPick,
    isPlaying: Boolean,
    listenerName: String?,
    onClick: (TopPick, String) -> Unit,
    onLongPress: ((TopPick) -> Unit)?,
    onContinuePlayPause: (() -> Unit)? = null,
    compact: Boolean = false,
    embeddedInRow: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val text = cardText(pick, listenerName)
    val artUrl = pick.images.firstOrNull().artworkAt(HEADER_ART_PX)
    val seedArgb = rememberArtworkSeedArgb(artUrl)
    val accent = LocalReChordAccent.current
    val onAccent = LocalReChordOnAccent.current
    val pillBg = if (accent != Color.Unspecified) accent else MaterialTheme.colorScheme.primary
    val pillFg = if (onAccent != Color.Unspecified) onAccent else MaterialTheme.colorScheme.onPrimary
    val shadowTint = seedArgb?.let(::Color) ?: pillBg

    val interactionSource = remember { MutableInteractionSource() }
    val showPause = pick.kind == TopPickKind.CONTINUE_LISTENING && isPlaying
    val cardSpec = rememberGlassSurfaceSpec(role = GlassSurfaceRole.CARD)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (embeddedInRow) Modifier
                else Modifier.padding(horizontal = PAGE_GUTTER).padding(bottom = 18.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .then(if (embeddedInRow) Modifier else Modifier.widthIn(max = 640.dp))
                .fillMaxWidth()
                .heightIn(min = if (compact) 148.dp else 196.dp)
                .tactileCardPress(interactionSource)
                .coloredArtworkShadow(
                    tint = shadowTint,
                    elevation = 14.dp,
                    shape = HeroSpotlightShape,
                )
                .clip(HeroSpotlightShape)
                .background(cardSpec.fillColor, HeroSpotlightShape)
                .longPressMenuClickable(
                    onClick = { onClick(pick, text.title) },
                    onLongClick = onLongPress?.let { handler -> { handler(pick) } },
                    liftPadding = PaddingValues(horizontal = PAGE_GUTTER),
                    interactionSource = interactionSource,
                )
                .contextClick(onLongPress?.let { handler -> { handler(pick) } }),
        ) {
            if (!artUrl.isNullOrBlank()) {
                AsyncImage(
                    model = rememberCompactArtworkRequest(artUrl, HEADER_ART_PX),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }

            // Dual-axis WCAG-AA scrim (vertical bottom + RTL-aware start-side wash)
            // so eyebrow, title, and subtitle stay high-contrast on bright album art
            // in both Dark and Light app themes.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawBehind {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.00f to Color.Black.copy(alpha = 0.50f),
                                    0.42f to Color.Black.copy(alpha = 0.64f),
                                    1.00f to Color.Black.copy(alpha = 0.90f),
                                ),
                            ),
                        )
                        val isRtl = layoutDirection == LayoutDirection.Rtl
                        drawRect(
                            brush = Brush.linearGradient(
                                colorStops = arrayOf(
                                    0.00f to Color.Black.copy(alpha = 0.58f),
                                    0.65f to Color.Black.copy(alpha = 0.16f),
                                    1.00f to Color.Transparent,
                                ),
                                start = Offset(if (isRtl) size.width else 0f, 0f),
                                end = Offset(if (isRtl) 0f else size.width, 0f),
                            ),
                        )
                    },
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .rechordGlassArtworkOverlay(HeroSpotlightShape),
            )

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.Bottom,
            ) {
                if (text.eyebrow.isNotBlank()) {
                    Text(
                        text = text.eyebrow.uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.84f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    text = text.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (text.subtitle.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = text.subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Start,
                ) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .background(pillBg)
                            .clickable {
                                if (pick.kind == TopPickKind.CONTINUE_LISTENING && onContinuePlayPause != null) {
                                    onContinuePlayPause()
                                } else {
                                    onClick(pick, text.title)
                                }
                            }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (showPause) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = pillFg,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(if (showPause) Res.string.pause else Res.string.play),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = pillFg,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
