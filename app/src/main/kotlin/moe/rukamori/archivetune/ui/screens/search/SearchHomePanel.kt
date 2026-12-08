/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.screens.search

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.SearchHistory
import moe.rukamori.archivetune.innertube.pages.MoodAndGenres
import moe.rukamori.archivetune.ui.tv.LocalTvLayout
import moe.rukamori.archivetune.ui.tv.rememberTvFocusState
import moe.rukamori.archivetune.ui.tv.tvFocusTracker

private const val RecentSearchDisplayLimit = 20
private const val ExploreTileCount = 8
private val HomePanelHorizontalPadding = 24.dp

@Composable
internal fun SearchHomePanel(
    recentSearches: List<SearchHistory>,
    moodAndGenres: List<MoodAndGenres.Item>?,
    maxHeight: Dp,
    fillHeight: Boolean,
    onClearAll: () -> Unit,
    onPick: (String) -> Unit,
    onFill: (String) -> Unit,
    onRemove: (SearchHistory) -> Unit,
    onMoodClick: (MoodAndGenres.Item) -> Unit,
    onSeeAllMoods: () -> Unit,
) {
    val tv = LocalTvLayout.current
    val visibleRecents = remember(recentSearches) { recentSearches.take(RecentSearchDisplayLimit) }
    val exploreRows =
        remember(moodAndGenres) {
            moodAndGenres.orEmpty().take(ExploreTileCount).chunked(2)
        }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 8.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .then(if (fillHeight) Modifier.height(maxHeight) else Modifier.heightIn(max = maxHeight)),
    ) {
        item(key = "recents_header", contentType = "header") {
            SearchHomeSectionTitle(
                title = stringResource(R.string.search_recent_searches),
                action = if (visibleRecents.isNotEmpty()) stringResource(R.string.clear) else null,
                onAction = onClearAll,
            )
        }

        if (visibleRecents.isEmpty()) {
            item(key = "recents_empty", contentType = "empty") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = HomePanelHorizontalPadding, vertical = 10.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.history),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = stringResource(R.string.search_no_recent),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(
                items = visibleRecents,
                key = { history -> "recent_${history.id}" },
                contentType = { "recent" },
            ) { history ->
                RecentSearchRow(
                    query = history.query,
                    showActions = !tv,
                    onClick = { onPick(history.query) },
                    onFill = { onFill(history.query) },
                    onRemove = { onRemove(history) },
                    modifier = Modifier.animateItem(),
                )
            }
        }

        if (exploreRows.isNotEmpty()) {
            item(key = "explore_header", contentType = "header") {
                SearchHomeSectionTitle(
                    title = stringResource(R.string.search_explore),
                    action = stringResource(R.string.see_all),
                    onAction = onSeeAllMoods,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            itemsIndexed(
                items = exploreRows,
                key = { index, _ -> "explore_row_$index" },
                contentType = { _, _ -> "explore_row" },
            ) { _, row ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = HomePanelHorizontalPadding - 4.dp, vertical = 5.dp),
                ) {
                    row.forEach { item ->
                        ExploreMoodTile(
                            item = item,
                            onClick = { onMoodClick(item) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SearchHomeSectionTitle(
    title: String,
    action: String?,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = HomePanelHorizontalPadding, end = HomePanelHorizontalPadding - 12.dp, top = 10.dp, bottom = 4.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (action != null) {
            Text(
                text = action,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onAction)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentSearchRow(
    query: String,
    showActions: Boolean,
    onClick: () -> Unit,
    onFill: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = rememberTvFocusState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .fillMaxWidth()
                .tvFocusTracker(focus)
                .background(
                    if (focus.focused) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                    } else {
                        Color.Transparent
                    },
                )
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onFill,
                )
                .padding(start = HomePanelHorizontalPadding, end = if (showActions) 8.dp else HomePanelHorizontalPadding)
                .heightIn(min = 48.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.history),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = query,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (showActions) {
            IconButton(onClick = onFill) {
                Icon(
                    painter = painterResource(R.drawable.arrow_top_left),
                    contentDescription = stringResource(R.string.search_fill_query),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onRemove) {
                Icon(
                    painter = painterResource(R.drawable.close),
                    contentDescription = stringResource(R.string.remove_from_history),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun ExploreMoodTile(
    item: MoodAndGenres.Item,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = remember(item.stripeColor) { Color(item.stripeColor) }
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    val background = remember(accent, container) { lerp(container, accent, 0.24f) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .height(56.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(background)
                .clickable(onClick = onClick),
    ) {
        Box(
            modifier =
                Modifier
                    .width(6.dp)
                    .fillMaxHeight()
                    .background(accent),
        )
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp),
        )
    }
}
