package sightline.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import sightline.OnBack
import sightline.camera.Plate
import sightline.tr

// The parts of iOS that the screens are made of

/** A button of iOS has no waves. It fades while the finger is on it. */
@Composable
fun Modifier.tap(enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier {
    val touch = remember { MutableInteractionSource() }
    val down by touch.collectIsPressedAsState()
    val alpha by animateFloatAsState(if (down) 0.45f else 1f, tween(if (down) 0 else 250))
    return graphicsLayer { this.alpha = alpha }.clickable(touch, null, enabled, role = role, onClick = onClick)
}

/** What scrolls goes out of sight at the left and the right edge. */
fun Modifier.fadeEdges(edge: Dp = 18.dp) = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
    drawContent()
    val part = edge.toPx() / size.width
    drawRect(Brush.horizontalGradient(0f to Color.Transparent, part to Color.Black, 1 - part to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
}

/** The ground of a control on the picture. */
@Composable
fun Modifier.glass(round: Dp, edge: Color = Tint.edge, back: Color = Tint.glass) =
    clip(RoundedCornerShape(round)).background(back).border(0.7.dp, edge, RoundedCornerShape(round))

@Composable
fun Title(text: String, modifier: Modifier = Modifier) = Words(text, modifier, size = 30, weight = FontWeight.Bold, lines = 1)

/** The name of a camera as it is written on it. [height] is that of the large letters, which are 100 high in the outline. */
@Composable
fun Lettering(plate: Plate, name: String, height: Dp, modifier: Modifier = Modifier) {
    val image = remember(plate) {
        ImageVector.Builder(defaultWidth = plate.width.dp, defaultHeight = plate.height.dp, viewportWidth = plate.width.toFloat(), viewportHeight = plate.height.toFloat())
            .addPath(addPathNodes(plate.outline), fill = SolidColor(Color.White)).build()
    }
    Image(image, name, modifier.size(height * plate.width / 100, height * plate.height / 100), colorFilter = ColorFilter.tint(Tint.ink))
}

enum class Weight { Main, Quiet, Danger }

@Composable
fun Push(text: String, modifier: Modifier = Modifier, weight: Weight = Weight.Quiet, enabled: Boolean = true, onClick: () -> Unit) {
    val main = weight == Weight.Main && enabled
    Box(
        modifier.tap(enabled, onClick = onClick).clip(CircleShape).background(if (main) Tint.fill else Tint.raised)
            .heightIn(min = 46.dp).padding(horizontal = 20.dp),
        Alignment.Center,
    ) { Words(text, color = if (!enabled) Tint.dim else if (main) Color.Black else if (weight == Weight.Danger) Tint.record else Tint.ink, weight = FontWeight.SemiBold, align = TextAlign.Center, lines = 1) }
}

/** A button of words only. */
@Composable
fun WordButton(text: String, modifier: Modifier = Modifier, color: Color = Tint.accent, onClick: () -> Unit) =
    Box(modifier.tap(onClick = onClick).heightIn(min = 40.dp).padding(horizontal = 8.dp), Alignment.Center) { Words(text, color = color, lines = 1) }

@Composable
fun RoundButton(icon: ImageVector, name: String, modifier: Modifier = Modifier, color: Color = Tint.ink, onClick: () -> Unit) =
    Box(modifier.tap(onClick = onClick).size(44.dp).glass(22.dp), Alignment.Center) { Glyph(icon, name, color = color) }

@Composable
fun Dot(color: Color, size: Dp = 8.dp, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit = {}) =
    Box(modifier.size(size).clip(CircleShape).background(color), Alignment.Center, content = content)

/** A question before something that nobody can undo by a tap. [answers] get the width for their buttons, and [no] does nothing. */
@Composable
fun Ask(title: String, about: String, onClose: () -> Unit, no: String = tr("Keep"), answers: @Composable ColumnScope.(Modifier) -> Unit) {
    OnBack(run = onClose)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(null, null, onClick = onClose), Alignment.Center) {
        Column(
            Modifier.width(310.dp).clip(RoundedCornerShape(26.dp)).background(Tint.bar).clickable(null, null) { }.padding(18.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
        ) {
            Words(title, size = 18, weight = FontWeight.SemiBold, align = TextAlign.Center)
            Words(about, Modifier.padding(bottom = 6.dp), size = 14, color = Tint.dim, align = TextAlign.Center)
            answers(Modifier.fillMaxWidth())
            Push(no, Modifier.fillMaxWidth(), onClick = onClose)
        }
    }
}

/** Rows on one panel, with a title above and an explanation below. */
@Composable
fun Group(title: String? = null, about: String? = null, modifier: Modifier = Modifier, rows: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth()) {
        if (title != null) Words(title, Modifier.padding(start = 16.dp, bottom = 7.dp), weight = FontWeight.SemiBold, color = Tint.dim)
        Box(Modifier.clip(RoundedCornerShape(20.dp)).background(Tint.panel)) {
            Column(Modifier.offset(y = (-1).dp), content = rows) // the line above the first row is out of sight
        }
        if (about != null) Words(about, Modifier.padding(horizontal = 16.dp, vertical = 7.dp), size = 13, color = Tint.dim)
    }

/** One row of a [Group]. */
@Composable
fun Line(
    title: String, modifier: Modifier = Modifier, about: String? = null, color: Color = Tint.ink, start: @Composable () -> Unit = {},
    end: @Composable RowScope.() -> Unit = {},
) = Row(
    modifier.fillMaxWidth().line().heightIn(min = 50.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    start()
    Column(Modifier.weight(1f)) {
        Words(title, color = color)
        if (about != null) Words(about, size = 13, color = Tint.dim)
    }
    end()
}

/** The thin line that parts a row from the one above. */
@Composable
fun Modifier.line(): Modifier {
    val color = Tint.line
    return drawBehind { drawLine(color, Offset(16.dp.toPx(), 0f), Offset(size.width - 16.dp.toPx(), 0f), 1.dp.toPx()) }
}

@Composable
fun SwitchLine(title: String, about: String?, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    Line(title, Modifier.clickable(null, null, enabled, role = Role.Switch) { onChange(!on) }, about) {
        val x by animateDpAsState(if (on) 20.dp else 0.dp, spring(0.8f, Spring.StiffnessMediumLow))
        val back by animateColorAsState(if (on) Tint.good else Tint.line)
        Box(Modifier.size(51.dp, 31.dp).clip(CircleShape).background(back).padding(2.dp), Alignment.CenterStart) {
            Dot(Color.White, 27.dp, Modifier.offset { IntOffset(x.roundToPx(), 0) })
        }
    }

/** A few choices side by side. The light ground slides to the one that counts. */
@Composable
fun <T> Segments(all: List<T>, now: T, name: (T) -> String, modifier: Modifier = Modifier, onPick: (T) -> Unit) =
    BoxWithConstraints(modifier.height(34.dp).clip(CircleShape).background(Tint.raised)) {
        val wide = maxWidth / all.size
        val x by animateDpAsState(wide * all.indexOf(now).coerceAtLeast(0), spring(0.85f, Spring.StiffnessMediumLow))
        Box(Modifier.offset { IntOffset(x.roundToPx(), 0) }.width(wide).fillMaxHeight().padding(2.dp).clip(CircleShape).background(Tint.thumb))
        Row {
            for (one in all) Box(
                Modifier.weight(1f).fillMaxHeight().clickable(null, null, role = Role.Tab) { onPick(one) }.semantics { selected = one == now },
                Alignment.Center,
            ) { Words(name(one), size = 14, weight = if (one == now) FontWeight.SemiBold else FontWeight.Medium, lines = 1) }
        }
    }

// Menus that open at the button that the finger touched

class MenuItem(val name: String, val on: Boolean, val onPick: () -> Unit)
class Menu(val at: Rect, val items: List<MenuItem>, val tint: Tints)

/** The menu that is open. [MenuLayer] draws it above all screens. */
val LocalMenu = staticCompositionLocalOf<MutableState<Menu?>> { mutableStateOf(null) }

/** Opens a menu here. */
@Composable
fun Modifier.menu(enabled: Boolean = true, items: () -> List<MenuItem>): Modifier {
    val open = LocalMenu.current
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val tint = Tint
    return onGloballyPositioned { place[0] = it }.tap(enabled, Role.DropdownList) {
        place[0]?.takeIf { it.isAttached }?.let { open.value = Menu(it.boundsInRoot(), items(), tint) }
    }
}

@Composable
fun MenuLine(title: String, value: String, about: String? = null, items: () -> List<MenuItem>) = Line(title, Modifier.menu(items = items), about) {
    Words(value, color = Tint.dim, lines = 1)
    Glyph(Icons.upDown, null, size = 16.dp, color = Tint.dim)
}

/** The menu has the colors of its button. If they are not the light ones, [clear] lets the live picture shine through. */
@Composable
fun MenuLayer(clear: Boolean) {
    val open = LocalMenu.current
    val menu = open.value ?: return
    CompositionLocalProvider(LocalTint provides menu.tint) { OpenMenu(menu, clear && menu.tint !== lightTints) { open.value = null } }
}

@Composable
private fun OpenMenu(menu: Menu, clear: Boolean, close: () -> Unit) {
    OnBack(run = close)
    val grown = remember(menu) { Animatable(0f) }
    LaunchedEffect(menu) { grown.animateTo(1f, spring(0.82f, 500f)) }
    val rowHeight = 44.dp
    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(menu) { detectTapGestures { close() } }.semantics { contentDescription = tr("Close the menu") }) {
        val room = maxHeight - 24.dp
        val down = menu.at.center.y < constraints.maxHeight / 2 // where there is more room
        Box(
            Modifier.layout { measurable, limits ->
                val gap = 6.dp.roundToPx()
                val rim = 12.dp.roundToPx()
                val box = measurable.measure(limits.copy(minWidth = 0, minHeight = 0))
                val right = menu.at.center.x > limits.maxWidth / 2 // the menu grows to the middle of the screen
                val x = (if (right) menu.at.right.toInt() - box.width else menu.at.left.toInt()).coerceIn(rim, maxOf(rim, limits.maxWidth - rim - box.width))
                val y = (if (down) menu.at.bottom.toInt() + gap else menu.at.top.toInt() - gap - box.height)
                    .coerceIn(rim, maxOf(rim, limits.maxHeight - rim - box.height))
                layout(limits.maxWidth, limits.maxHeight) { box.place(x, y) }
            }.graphicsLayer {
                val size = 0.7f + 0.3f * grown.value
                scaleX = size
                scaleY = size
                alpha = grown.value.coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(0.5f, if (down) 0f else 1f)
            }.width(270.dp).heightIn(max = minOf(room, 420.dp)).clip(RoundedCornerShape(22.dp)).background(if (clear) Tint.darkGlass else Tint.bar)
                .border(0.7.dp, Tint.edge, RoundedCornerShape(22.dp)).pointerInput(Unit) { detectTapGestures { } },
        ) {
            val before = with(LocalDensity.current) { rowHeight.roundToPx() }
            val scroll = rememberScrollState((menu.items.indexOfFirst { it.on } - 2).coerceAtLeast(0) * before)
            Column(Modifier.verticalScroll(scroll).padding(vertical = 6.dp)) {
                for (item in menu.items) Row(
                    Modifier.fillMaxWidth().clickable(role = Role.RadioButton) {
                        close()
                        item.onPick()
                    }.semantics { selected = item.on }.heightIn(min = rowHeight).padding(horizontal = 14.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(18.dp)) { if (item.on) Glyph(Icons.check, null, size = 18.dp, color = Tint.accent) }
                    val color = if (item.on) Tint.accent else if (clear) Tint.accent.copy(alpha = 0.75f) else Tint.ink
                    Words(item.name, Modifier.weight(1f), color = color, weight = if (item.on) FontWeight.SemiBold else FontWeight.Medium, lines = 2)
                }
            }
        }
    }
}
