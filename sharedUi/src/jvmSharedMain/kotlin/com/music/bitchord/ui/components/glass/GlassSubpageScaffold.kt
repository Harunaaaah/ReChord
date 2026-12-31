package com.music.bitchord.ui.components.glass

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Maximum comfortable reading measure for centered single-column subpages on tablets/landscape. */
val SUBPAGE_MAX_CONTENT_WIDTH: Dp = 760.dp

/**
 * Single source of truth for Settings, Integrations, and Download subpage layout containers.
 *
 * Enforces consistent safe-area [contentPadding], optional [horizontalPadding] inset,
 * full-width vertical scrolling (so side-margin drags on tablets still scroll), and a
 * centered [maxContentWidth] reading measure on wide screens.
 */
@Composable
fun ReChordSubpageScaffold(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalPadding: Dp = 0.dp,
    verticalSpacing: Dp = 0.dp,
    maxContentWidth: Dp = SUBPAGE_MAX_CONTENT_WIDTH,
    scrollable: Boolean = true,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(if (scrollable) Modifier.verticalScroll(scrollState) else Modifier)
            .padding(contentPadding),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = maxContentWidth)
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            content = content,
        )
    }
}
