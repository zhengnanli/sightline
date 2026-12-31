package sightline.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import sightline.camera.Choice
import sightline.camera.SettingState

private val STEP = 62.dp

/** An engraved dial, seen from the side: turn it, and the value under the mark counts when the hand lets go. The picture shines through. */
@Composable
fun Dial(setting: SettingState, modifier: Modifier = Modifier, eachNotch: Boolean = false, onPick: (Choice) -> Unit) =
    key(setting.choices) {
        val now = setting.choices.indexOf(setting.current).coerceAtLeast(0)
        val current by rememberUpdatedState(now)
        val pick by rememberUpdatedState(onPick)
        val list = rememberLazyListState(now)
        val scope = rememberCoroutineScope()
        val haptics = LocalHapticFeedback.current
        val middle by remember {
            derivedStateOf {
                val layout = list.layoutInfo
                val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index ?: now
            }
        }
        LaunchedEffect(Unit) { // each notch
            snapshotFlow { middle }.drop(1).collect {
                if (!list.isScrollInProgress) return@collect
                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                if (eachNotch) pick(setting.choices[it])
            }
        }
        LaunchedEffect(Unit) { // the hand lets go
            snapshotFlow { list.isScrollInProgress }.drop(1).filter { !it }.collect {
                if (middle != current) {
                    pick(setting.choices[middle])
                    delay(1500.milliseconds)
                    if (middle != current) list.animateScrollToItem(current) // the camera said no
                }
            }
        }
        LaunchedEffect(now) { if (!list.isScrollInProgress && middle != now) list.animateScrollToItem(now) }

        BoxWithConstraints(modifier.height(62.dp).fadeEdges(90.dp).drawWithContent {
            drawContent()
            mark()
        }) {
            LazyRow(
                state = list, flingBehavior = rememberSnapFlingBehavior(list),
                contentPadding = PaddingValues(horizontal = (maxWidth - STEP) / 2),
            ) {
                itemsIndexed(setting.choices) { index, choice ->
                    val here = index == middle
                    Box(
                        Modifier.width(STEP).fillMaxHeight().clickable(null, null) { scope.launch { list.animateScrollToItem(index) } }
                            .drawBehind { notches(here) }.padding(bottom = 8.dp),
                        Alignment.BottomCenter,
                    ) {
                        val long = choice.label.length > 7
                        Words(
                            choice.label, size = if (here && !long) 19 else if (long) 12 else 15, lines = if (long) 2 else 1, align = TextAlign.Center,
                            color = if (here) Tint.accent else Tint.accent.copy(alpha = 0.65f), weight = if (here) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }

private fun DrawScope.notches(here: Boolean) {
    for (part in 0..4) {
        val x = size.width * (part + 0.5f) / 5
        val main = part == 2
        drawLine(
            if (main && here) Tint.accent else Color.White.copy(alpha = if (main) 0.8f else 0.35f),
            Offset(x, 10.dp.toPx()), Offset(x, (if (main) 21 else 16).dp.toPx()), (if (main) 1.6f else 1f).dp.toPx(),
        )
    }
}

private fun DrawScope.mark() {
    val half = 5.dp.toPx()
    val path = Path().apply {
        moveTo(center.x - half, 0f)
        lineTo(center.x + half, 0f)
        lineTo(center.x, half * 1.4f)
        close()
    }
    drawPath(path, Tint.accent)
}
