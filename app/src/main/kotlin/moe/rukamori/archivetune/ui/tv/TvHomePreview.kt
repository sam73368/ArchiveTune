/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.debounce
import moe.rukamori.archivetune.ui.utils.YtimgResizePolicy
import moe.rukamori.archivetune.ui.utils.resize

@Stable
class TvFocusedPreview {
    var artworkUrl by mutableStateOf<String?>(null)
}

val LocalTvFocusedPreview = staticCompositionLocalOf<TvFocusedPreview?> { null }

@Composable
fun Modifier.tvPreviewOnFocus(artworkUrl: String?): Modifier {
    val preview = LocalTvFocusedPreview.current ?: return this
    return onFocusChanged { if (it.hasFocus && artworkUrl != null) preview.artworkUrl = artworkUrl }
}

private const val TvBackdropSettleMs = 320L

private const val TvBackdropFadeMs = 320

private const val TvBackdropAlpha = 0.42f

private const val TvBackdropImagePx = 480

@OptIn(kotlinx.coroutines.FlowPreview::class)
@Composable
fun BoxScope.TvHomeBackdrop(
    preview: TvFocusedPreview,
    fallbackArtworkUrl: String?,
) {
    var shown by remember { mutableStateOf(preview.artworkUrl ?: fallbackArtworkUrl) }
    var incoming by remember { mutableStateOf<String?>(null) }
    var incomingReady by remember { mutableStateOf(false) }
    val fade = remember { Animatable(0f) }
    LaunchedEffect(preview, fallbackArtworkUrl) {
        snapshotFlow { preview.artworkUrl ?: fallbackArtworkUrl }
            .debounce(TvBackdropSettleMs)
            .collect { url ->
                if (url == incoming) return@collect
                if (incoming != null && fade.value >= 0.5f) shown = incoming
                incoming = url.takeIf { it != shown }
                incomingReady = false
                fade.snapTo(0f)
            }
    }
    LaunchedEffect(incoming, incomingReady) {
        val next = incoming ?: return@LaunchedEffect
        if (!incomingReady) return@LaunchedEffect
        fade.animateTo(1f, tween(TvBackdropFadeMs))
        shown = next
        incoming = null
        incomingReady = false
        fade.snapTo(0f)
    }
    Box(
        modifier =
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(0.62f)
                .height(420.dp)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), endX = size.width * 0.45f),
                        blendMode = BlendMode.DstIn,
                    )
                    drawRect(
                        brush = Brush.verticalGradient(listOf(Color.Black, Color.Transparent)),
                        blendMode = BlendMode.DstIn,
                    )
                },
    ) {
        for (url in listOfNotNull(shown, incoming).distinct()) {
            key(url) {
                AsyncImage(
                    model = url.resize(TvBackdropImagePx, TvBackdropImagePx, ytimgResizePolicy = YtimgResizePolicy.PreserveOriginal),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onSuccess = { if (url == incoming) incomingReady = true },
                    onError = {
                        if (url == incoming) {
                            incoming = null
                            incomingReady = false
                        }
                    },
                    modifier =
                        Modifier.fillMaxSize().graphicsLayer {
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                            val pending = incoming
                            alpha =
                                when {
                                    pending == null -> TvBackdropAlpha
                                    url == pending -> TvBackdropAlpha * fade.value
                                    else -> TvBackdropAlpha * (1f - fade.value)
                                }
                        },
                )
            }
        }
    }
}
