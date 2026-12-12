/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.constrainWidth
import kotlin.math.roundToInt
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val LocalTvLayout = staticCompositionLocalOf { false }

@Composable
fun tvFocusIndication(): androidx.compose.foundation.Indication? =
    if (LocalTvLayout.current) androidx.compose.foundation.LocalIndication.current else null

@Composable
fun Modifier.tvFocusableScroll(state: ScrollState): Modifier {
    if (!LocalTvLayout.current) return this
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 140.dp.toPx() }
    val focus = rememberTvFocusState()
    return this
        .tvFocusRing(focus, 12.dp, 2.dp)
        .tvFocusTracker(focus)
        .onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            val direction =
                when (event.key) {
                    Key.DirectionDown -> 1f
                    Key.DirectionUp -> -1f
                    else -> return@onKeyEvent false
                }
            val canMove = if (direction > 0f) state.canScrollForward else state.canScrollBackward
            if (!canMove) return@onKeyEvent false
            scope.launch { state.animateScrollBy(direction * step) }
            true
        }.focusable()
}

class TvFocusState {
    var focused by mutableStateOf(false)
}

@Composable
fun rememberTvFocusState(): TvFocusState = remember { TvFocusState() }

fun Modifier.tvFocusTracker(state: TvFocusState): Modifier = onFocusChanged { state.focused = it.hasFocus }

@Composable
fun Modifier.tvFocusScale(
    state: TvFocusState,
    focusedScale: Float = TvTokens.FocusScale,
): Modifier {
    val scale =
        remember(state) {
            Animatable(if (Snapshot.withoutReadObservation { state.focused }) focusedScale else 1f)
        }
    LaunchedEffect(state, focusedScale) {
        snapshotFlow { state.focused }.collectLatest { focused ->
            scale.animateTo(if (focused) focusedScale else 1f, tween(150))
        }
    }
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

fun Modifier.tvLerpWidth(
    from: Dp,
    to: Dp,
    fraction: () -> Float,
): Modifier =
    layout { measurable, constraints ->
        val start = from.toPx()
        val target = (start + (to.toPx() - start) * fraction()).roundToInt().coerceAtLeast(0)
        val width = constraints.constrainWidth(target)
        val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        layout(width, placeable.height) { placeable.place(0, 0) }
    }

fun Modifier.tvFocusRing(
    state: TvFocusState,
    corner: Dp,
    width: Dp = 2.5.dp,
): Modifier =
    drawWithContent {
        drawContent()
        if (state.focused) {
            val stroke = width.toPx()
            val gap = 1.5.dp.toPx()
            val inset = stroke / 2 + gap
            drawRoundRect(
                color = TvTokens.FocusRing,
                topLeft = Offset(-inset, -inset),
                size = Size(size.width + inset * 2, size.height + inset * 2),
                cornerRadius = CornerRadius(corner.toPx() + inset),
                style = Stroke(width = stroke),
            )
        }
    }
