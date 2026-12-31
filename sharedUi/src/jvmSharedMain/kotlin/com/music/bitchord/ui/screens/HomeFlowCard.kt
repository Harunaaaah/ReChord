package com.music.bitchord.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.FlowMood
import com.music.bitchord.data.settings.AccentStyle
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.home_flow
import com.music.bitchord.sharedui.resources.home_flow_chill
import com.music.bitchord.sharedui.resources.home_flow_discovery
import com.music.bitchord.sharedui.resources.home_flow_energy
import com.music.bitchord.sharedui.resources.home_flow_focus
import com.music.bitchord.sharedui.resources.home_flow_for_you
import com.music.bitchord.sharedui.resources.home_flow_late_night
import com.music.bitchord.sharedui.resources.home_flow_subtitle
import com.music.bitchord.sharedui.resources.play
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.glass.GlassSurfaceRole
import com.music.bitchord.ui.components.glass.applyGlassSurfaceSpec
import com.music.bitchord.ui.components.glass.glassTopSheen
import com.music.bitchord.ui.components.glass.rememberGlassSurfaceSpec
import com.music.bitchord.ui.components.glass.resolveGlassChipContentColor
import com.music.bitchord.ui.icons.rounded.AutoAwesome
import com.music.bitchord.ui.theme.LocalAccentStyle
import com.music.bitchord.ui.theme.LocalReChordAccent
import com.music.bitchord.ui.theme.LocalReChordGradient
import com.music.bitchord.ui.theme.LocalReChordOnAccent
import com.music.bitchord.ui.theme.isAmoledScheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val FlowCardShape = RoundedCornerShape(20.dp)

internal fun FlowMood.labelRes(): StringResource = when (this) {
    FlowMood.FOR_YOU -> Res.string.home_flow_for_you
    FlowMood.CHILL -> Res.string.home_flow_chill
    FlowMood.FOCUS -> Res.string.home_flow_focus
    FlowMood.ENERGY -> Res.string.home_flow_energy
    FlowMood.LATE_NIGHT -> Res.string.home_flow_late_night
    FlowMood.DISCOVERY -> Res.string.home_flow_discovery
}

/**
 * One-tap endless mood mix card (**FLOW**) positioned below the Hero Spotlight
 * on Home. Uses custom non-M3 horizontally scrollable pills with `>= 48.dp`
 * touch targets and `maxLines = 1, softWrap = false`.
 */
@Composable
internal fun HomeFlowCard(
    onPlayMood: (FlowMood, String) -> Unit,
    loadingMood: FlowMood? = null,
    selectedMood: FlowMood? = null,
    onSelectMood: ((FlowMood) -> Unit)? = null,
    embeddedInRow: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var localSelectedMood by rememberSaveable { mutableStateOf(FlowMood.FOR_YOU) }
    val activeMood = selectedMood ?: localSelectedMood
    val selectedLabel = stringResource(activeMood.labelRes())

    val colorScheme = MaterialTheme.colorScheme
    val background = colorScheme.background
    val isAmoled = colorScheme.isAmoledScheme()
    val isDark = background.luminance() < 0.5f
    val accentStyle = LocalAccentStyle.current
    val accent = LocalReChordAccent.current
    val onAccent = LocalReChordOnAccent.current
    val gradient = LocalReChordGradient.current

    val resolvedAccent = if (accent != Color.Unspecified) accent else MaterialTheme.colorScheme.primary
    val resolvedOnAccent = if (onAccent != Color.Unspecified) onAccent else MaterialTheme.colorScheme.onPrimary
    val cardSpec = rememberGlassSurfaceSpec(role = GlassSurfaceRole.CARD)

    val washColors = if (!isAmoled && accentStyle != AccentStyle.MONOCHROME && gradient.size >= 2) {
        val alpha = if (isDark) 0.16f else 0.09f
        gradient.map { it.copy(alpha = alpha) }
    } else {
        emptyList()
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (embeddedInRow) Modifier
                else Modifier.padding(horizontal = PAGE_GUTTER).padding(bottom = 22.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .then(if (embeddedInRow) Modifier else Modifier.widthIn(max = 640.dp))
                .fillMaxWidth()
                .then(if (embeddedInRow) Modifier.heightIn(min = 196.dp) else Modifier)
                .clip(FlowCardShape)
                .background(cardSpec.fillColor, FlowCardShape)
                .drawBehind {
                    if (washColors.size >= 2) {
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = washColors,
                                start = Offset.Zero,
                                end = Offset(size.width, size.height),
                            ),
                        )
                    }
                }
                .glassTopSheen(cardSpec)
                .border(cardSpec.borderWidthDp.dp, cardSpec.borderColor, FlowCardShape)
                .padding(vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(resolvedAccent.copy(alpha = if (isDark) 0.18f else 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = resolvedAccent,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.home_flow),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(Res.string.home_flow_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(resolvedAccent)
                        .clickable(enabled = loadingMood == null) {
                            onPlayMood(activeMood, selectedLabel)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (loadingMood != null) {
                        CircularProgressIndicator(
                            color = resolvedOnAccent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(Res.string.play),
                            tint = resolvedOnAccent,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowMood.entries.forEach { mood ->
                    val label = stringResource(mood.labelRes())
                    val selected = mood == activeMood
                    val chipSpec = rememberGlassSurfaceSpec(
                        role = GlassSurfaceRole.CHIP,
                        selected = selected,
                    )
                    val pillContent = resolveGlassChipContentColor(
                        spec = chipSpec,
                        selected = selected,
                        isAmoled = isAmoled,
                        onSurface = colorScheme.onSurface,
                        onPrimary = resolvedOnAccent,
                    )
                    // Outer Box preserves a >= 48.dp accessible touch target while
                    // keeping the visual pill compact and sleek.
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .selectable(
                                selected = selected,
                                enabled = loadingMood == null,
                                role = Role.RadioButton,
                            ) {
                                localSelectedMood = mood
                                onSelectMood?.invoke(mood)
                                onPlayMood(mood, label)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .applyGlassSurfaceSpec(
                                    shape = CircleShape,
                                    spec = chipSpec,
                                    includeLiquidRim = false,
                                )
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = pillContent,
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
