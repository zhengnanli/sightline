package sightline.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.DragInteraction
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import sightline.camera.Choice
import sightline.camera.SettingState
import sightline.label
import sightline.language

private val STEP = 62.dp

/** What moves the dial. */
private enum class Mover { Hand, Tap, Camera }

/**
 * An engraved dial, seen from the side: turn it, and the value under the mark counts when the hand lets go. The picture shines through.
 * [onTurn] hears of each value that passes the mark under the hand.
 */
@Composable
fun Dial(setting: SettingState, modifier: Modifier = Modifier, font: FontFamily? = null, onTurn: (Choice) -> Unit = {}, onPick: (Choice) -> Unit) =
    key(setting.choices) {
        val now = setting.choices.indexOf(setting.current).coerceAtLeast(0)
        val current by rememberUpdatedState(now)
        val turn by rememberUpdatedState(onTurn)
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
        var mover by remember { mutableStateOf(Mover.Hand) }
        var settles by remember { mutableStateOf(false) } // the camera still takes what the hand chose
        suspend fun goTo(index: Int, by: Mover) {
            mover = by
            list.animateScrollToItem(index)
        }
        LaunchedEffect(Unit) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) mover = Mover.Hand } }
        LaunchedEffect(Unit) { // each notch
            snapshotFlow { middle }.drop(1).collect {
                if (!list.isScrollInProgress) return@collect
                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                if (mover == Mover.Hand) turn(setting.choices[it])
            }
        }
        LaunchedEffect(Unit) { // the hand lets go
            snapshotFlow { list.isScrollInProgress }.drop(1).collectLatest { moves ->
                if (moves) return@collectLatest
                val last = mover
                mover = Mover.Hand
                if (last == Mover.Camera) return@collectLatest
                if (middle != current) pick(setting.choices[middle])
                settles = true
                try {
                    delay(1500.milliseconds)
                } finally {
                    settles = false
                }
                if (middle != current) scope.launch { goTo(current, Mover.Camera) } // the camera said no
            }
        }
        LaunchedEffect(now) { if (!list.isScrollInProgress && !settles && middle != now) goTo(now, Mover.Camera) }

        // The letters of an iPhone are wider than those of Android, and the user can make them larger
        val measurer = rememberTextMeasurer()
        val widest = remember(measurer, font, language) {
            setting.choices.filter { !it.long }.maxOfOrNull { measurer.measure(label(it.label), wordStyle(19, FontWeight.Bold, font)).size.width } ?: 0
        }
        val tint = Tint
        val step = with(LocalDensity.current) { maxOf(STEP, widest.toDp() + 10.dp) }

        BoxWithConstraints(modifier.height(62.dp).fadeEdges(90.dp).drawWithContent {
            drawContent()
            mark(tint.accent)
        }) {
            LazyRow(
                state = list, flingBehavior = rememberSnapFlingBehavior(list),
                contentPadding = PaddingValues(horizontal = (maxWidth - step) / 2),
            ) {
                itemsIndexed(setting.choices) { index, choice ->
                    val here = index == middle
                    Box(
                        Modifier.width(step).fillMaxHeight().clickable(null, null) { scope.launch { goTo(index, Mover.Tap) } }
                            .drawBehind { notches(here, tint) }.padding(bottom = 8.dp),
                        Alignment.BottomCenter,
                    ) {
                        Words(
                            label(choice.label), size = if (choice.long) 12 else if (here) 19 else 15, lines = if (choice.long) 2 else 1, align = TextAlign.Center, font = font,
                            color = if (here) Tint.accent else Tint.accent.copy(alpha = 0.65f), weight = if (here) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }

/** Words get two lines. The characters of Chinese are twice as wide as letters. */
private val Choice.long get() = label(label).sumOf { (if (it > '\u2E80') 2 else 1).toInt() } > 7

private fun DrawScope.notches(here: Boolean, tint: Tints) {
    for (part in 0..4) {
        val x = size.width * (part + 0.5f) / 5
        val main = part == 2
        drawLine(
            if (main && here) tint.accent else tint.ink.copy(alpha = if (main) 0.8f else 0.35f),
            Offset(x, 10.dp.toPx()), Offset(x, (if (main) 21 else 16).dp.toPx()), (if (main) 1.6f else 1f).dp.toPx(),
        )
    }
}

private fun DrawScope.mark(color: Color) {
    val half = 5.dp.toPx()
    val path = Path().apply {
        moveTo(center.x - half, 0f)
        lineTo(center.x + half, 0f)
        lineTo(center.x, half * 1.4f)
        close()
    }
    drawPath(path, color)
}
