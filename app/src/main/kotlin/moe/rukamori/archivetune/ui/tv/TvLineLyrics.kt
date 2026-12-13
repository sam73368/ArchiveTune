/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.tv

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.mocharealm.accompanist.lyrics.core.model.ISyncedLine
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeLine
import com.mocharealm.accompanist.lyrics.core.model.synced.SyncedLine
import kotlin.math.abs

private const val TvLyricsAnchorFraction = 0.3f
private val TvLyricsDistanceAlpha = floatArrayOf(1f, 0.44f, 0.32f, 0.22f)
private const val TvLyricsColorMs = 220
private const val TvLyricsAnimatedJumpLines = 4

@Composable
fun TvLineLyrics(
    lines: List<ISyncedLine>,
    activeIndex: () -> Int,
    listState: LazyListState,
    textColor: Color,
    textStyle: TextStyle,
    secondaryTextStyle: TextStyle,
    showTranslation: Boolean,
    follow: Boolean,
    modifier: Modifier = Modifier,
) {
    val active by remember(activeIndex) { derivedStateOf(activeIndex) }
    BoxWithConstraints(modifier = modifier) {
        val viewportHeight = maxHeight
        LaunchedEffect(active, lines, follow) {
            val target = active
            if (!follow || target !in lines.indices) return@LaunchedEffect
            if (abs(target - listState.firstVisibleItemIndex) > TvLyricsAnimatedJumpLines) {
                listState.scrollToItem(target, 0)
            } else {
                listState.animateScrollToItem(target, 0)
            }
        }
        LazyColumn(
            state = listState,
            userScrollEnabled = false,
            contentPadding =
                PaddingValues(
                    top = viewportHeight * TvLyricsAnchorFraction,
                    bottom = viewportHeight * (1f - TvLyricsAnchorFraction),
                ),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(lines, key = { index, line -> "$index:${line.start}" }) { index, line ->
                TvLyricLine(
                    text = line.tvLineText(),
                    translation = if (showTranslation) line.tvTranslation() else null,
                    accompaniment = line is KaraokeLine.AccompanimentKaraokeLine,
                    distance = if (active < 0) TvLyricsDistanceAlpha.lastIndex else abs(index - active),
                    textColor = textColor,
                    textStyle = textStyle,
                    secondaryTextStyle = secondaryTextStyle,
                )
            }
        }
    }
}

@Composable
private fun TvLyricLine(
    text: String,
    translation: String?,
    accompaniment: Boolean,
    distance: Int,
    textColor: Color,
    textStyle: TextStyle,
    secondaryTextStyle: TextStyle,
) {
    val color by animateColorAsState(
        targetValue = textColor.copy(alpha = TvLyricsDistanceAlpha[distance.coerceIn(0, TvLyricsDistanceAlpha.lastIndex)]),
        animationSpec = tween(TvLyricsColorMs),
        label = "tvLyricColor",
    )
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        if (text.isNotBlank()) {
            Text(
                text = text,
                style = if (accompaniment) secondaryTextStyle else textStyle,
                color = color,
            )
        }
        if (!translation.isNullOrBlank()) {
            Text(
                text = translation,
                style = secondaryTextStyle,
                color = color.copy(alpha = color.alpha * 0.7f),
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

private fun ISyncedLine.tvLineText(): String =
    when (this) {
        is KaraokeLine -> syllables.joinToString("") { it.content }
        is SyncedLine -> content
        else -> ""
    }

private fun ISyncedLine.tvTranslation(): String? =
    when (this) {
        is KaraokeLine -> translation
        is SyncedLine -> translation
        else -> null
    }?.trim()?.takeIf { it.isNotEmpty() }
