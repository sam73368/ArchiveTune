/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.screens.search

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.ui.component.ItemThumbnail
import moe.rukamori.archivetune.ui.component.ytItemTypeLabel
import moe.rukamori.archivetune.utils.joinByBullet

internal class TopResultAction(
    @DrawableRes val iconRes: Int,
    val label: String,
    val onClick: () -> Unit,
)

internal fun YTItem.canBeTopResultCard(): Boolean =
    when (this) {
        is SongItem, is AlbumItem, is ArtistItem, is PlaylistItem -> true
        is PodcastItem, is EpisodeItem -> false
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SearchTopResultCard(
    item: YTItem,
    isActive: Boolean,
    isPlaying: Boolean,
    onOpen: () -> Unit,
    onLongClick: (() -> Unit)?,
    primaryAction: TopResultAction?,
    secondaryAction: TopResultAction?,
    modifier: Modifier = Modifier,
) {
    val typeLabel = ytItemTypeLabel(item)
    val details =
        when (item) {
            is SongItem -> joinByBullet(item.artists.joinToString { it.name }, item.album?.name, item.viewCountText)
            is AlbumItem -> joinByBullet(item.artists?.joinToString { it.name }, item.year?.toString())
            is ArtistItem -> joinByBullet(item.subscriberCountText ?: item.monthlyListenerCountText)
            is PlaylistItem -> joinByBullet(item.author?.name, item.songCountText)
            is PodcastItem -> joinByBullet(item.author?.name)
            is EpisodeItem -> joinByBullet(item.podcast?.name, item.durationText)
        }
    val cardShape = RoundedCornerShape(24.dp)
    val tint = MaterialTheme.colorScheme.primary
    val container = MaterialTheme.colorScheme.surfaceContainer
    val background =
        remember(tint, container) {
            Brush.linearGradient(listOf(tint.copy(alpha = 0.16f), container, container))
        }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(cardShape)
                .background(background)
                .combinedClickable(onClick = onOpen, onLongClick = onLongClick)
                .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ItemThumbnail(
                thumbnailUrl = item.thumbnail,
                isActive = isActive,
                isPlaying = isPlaying,
                shape = if (item is ArtistItem) CircleShape else RoundedCornerShape(14.dp),
                modifier = Modifier.size(88.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                if (typeLabel != null) {
                    Text(
                        text = typeLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (details.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = details,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (primaryAction != null || secondaryAction != null) {
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                primaryAction?.let { action ->
                    TopResultActionPill(action = action, emphasized = true)
                }
                secondaryAction?.let { action ->
                    TopResultActionPill(action = action, emphasized = false)
                }
            }
        }
    }
}

@Composable
private fun TopResultActionPill(
    action: TopResultAction,
    emphasized: Boolean,
) {
    val container =
        if (emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest
    val content =
        if (emphasized) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(container)
                .clickable(onClick = action.onClick)
                .padding(start = 14.dp, end = 18.dp, top = 9.dp, bottom = 9.dp),
    ) {
        Icon(
            painter = painterResource(action.iconRes),
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = action.label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = content,
            maxLines = 1,
        )
    }
}
