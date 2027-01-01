package sightline.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import sightline.Model
import sightline.Place
import sightline.Prefs
import sightline.Tool
import sightline.camera.Camera
import sightline.camera.CameraState
import sightline.camera.Choice
import sightline.camera.Countdown
import sightline.camera.Curve
import sightline.camera.Frame
import sightline.camera.Setting
import sightline.camera.stops
import sightline.label
import sightline.picture.Look
import sightline.picture.Monitor
import sightline.picture.Scope
import sightline.picture.Scopes
import sightline.picture.bitmapOf
import sightline.picture.falseColorKey
import sightline.tr

/** A live picture that is ready for the screen. */
internal class Live(val picture: ImageBitmap, val frame: Frame, val scope: ImageBitmap?, val rate: Int, val black: Int, val clipped: Int)

/** The values that stand under the picture. */
private val shown = listOf(
    Setting.Mode, Setting.Shutter, Setting.Aperture, Setting.Iso, Setting.Compensation, Setting.WhiteBalance, Setting.Kelvin,
    Setting.Look, Setting.FocusMode, Setting.FocusArea, Setting.Release, Setting.ShutterType, Setting.Metering, Setting.Stabilizer,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ViewScreen(model: Model, camera: Camera, wide: Boolean) {
    val state by camera.state.collectAsState()
    val prefs by model.prefs.collectAsState()
    val live = rememberLive(camera, prefs.scope.takeIf { Tool.Scope in prefs.tools }, state.curve)
    val lut = rememberLut(model, prefs, state.curve)
    var open by remember { mutableStateOf<Setting?>(null) }
    var clean by remember { mutableStateOf(false) }

    val set: (Setting, Choice) -> Unit = { setting, choice -> model.act { camera.set(setting, choice) } }
    val onDial = { setting: Setting -> open = if (open == setting) null else setting }
    val dial = @Composable { DialPanel(model, camera, state, open, Modifier.fillMaxWidth()) }

    var pictureHeight by remember { mutableStateOf(0) }
    val windows = @Composable {
        val form = if (wide) "wide" else "tall"
        val ground = if (wide) Tint.glass else Color(0xD9000000) // their traces are light, and the page below the picture can be light too
        Floating(model, "status $form", { if (wide) IntOffset.Zero else IntOffset(0, pictureHeight - 40.dp.roundToPx()) }) { StatusLine(state, live, Tool.Info in prefs.tools) }
        if (Tool.Scope in prefs.tools) Floating(model, "scope $form", { IntOffset(it.width - (if (wide) 32 else 40).dp.roundToPx(), it.height) }) {
            ScopeView(live, ground, if (wide) Modifier.size(208.dp, 104.dp) else Modifier.size(300.dp, 110.dp))
        }
        if (state.video && Tool.Sound in prefs.tools) Floating(model, "sound $form", { IntOffset(it.width, it.height) }) {
            Sound(live, ground, Modifier.size(24.dp, if (wide) 104.dp else 110.dp))
        }
        if (Tool.FalseColor in prefs.tools) Floating(model, "key $form", { if (wide) IntOffset(it.width, it.height - 112.dp.roundToPx()) else IntOffset.Zero }) { FalseColorKey() }
    }

    if (wide) Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Picture(model, camera, live, prefs, lut, state, Modifier.align(Alignment.Center))
            if (!clean) OnPicture {
                Column(Modifier.padding(8.dp), Arrangement.spacedBy(8.dp)) {
                    Tools(model, prefs, Tool.entries.size)
                    Box(Modifier.weight(1f).fillMaxWidth()) { windows() }
                    dial()
                    if (prefs.meter) Meter(state, live, Modifier.align(Alignment.CenterHorizontally).widthIn(max = 440.dp))
                    Row(
                        Modifier.fillMaxWidth().fadeEdges(10.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp),
                    ) { Values(state, open, onDial, set) }
                }
            }
        }
        Column(Modifier.width(92.dp).fillMaxHeight().padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // The space at the top and at the bottom is for the round corners of a screen
            Column(Modifier.weight(1f).padding(top = 12.dp, bottom = 6.dp), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
                CameraFacts(model, camera, state, live)
                Spacer(Modifier.weight(1f))
                SelfTimer(model, prefs)
            }
            Release(model, camera, state, prefs)
            Column(Modifier.weight(1f).padding(bottom = 8.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
                Shots(state, Modifier.padding(top = 10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Magnifier(model, camera, state, live)
                    RoundButton(if (clean) Icons.eyeOff else Icons.eye, if (clean) tr("Show the overlays") else tr("Hide the overlays")) { clean = !clean }
                }
            }
        }
    } else Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Picture(model, camera, live, prefs, lut, state, Modifier.align(Alignment.TopCenter).onSizeChanged { pictureHeight = it.height })
            OnPicture { Box(Modifier.fillMaxSize().padding(horizontal = 8.dp)) { windows() } }
        }
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), Arrangement.spacedBy(8.dp)) {
            Tools(model, prefs, 5)
            dial()
            if (prefs.meter) Meter(state, live, Modifier)
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(6.dp)) { Values(state, open, onDial, set) }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) { CameraFacts(model, camera, state, live) }
            Release(model, camera, state, prefs)
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                Shots(state, Modifier)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelfTimer(model, prefs)
                    Magnifier(model, camera, state, live)
                }
            }
        }
    }
}

/** A small window. A finger moves it, and a double tap puts it back to its [home], which gets the free room around the window. */
@Composable
private fun Floating(model: Model, name: String, home: Density.(IntSize) -> IntOffset, content: @Composable () -> Unit) {
    val prefs by model.prefs.collectAsState()
    val saved = prefs.places[name]
    var moved by remember { mutableStateOf<IntOffset?>(null) }
    var free by remember { mutableStateOf(IntSize.Zero) }
    var at by remember { mutableStateOf(IntOffset.Zero) }
    LaunchedEffect(saved) { moved = null } // from now on the saved place counts
    val inside = { place: IntOffset, room: IntSize -> IntOffset(place.x.coerceIn(0, room.width), place.y.coerceIn(0, room.height)) }
    Box(
        Modifier.layout { measurable, limits ->
            val window = measurable.measure(limits.copy(minWidth = 0, minHeight = 0))
            val room = IntSize((limits.maxWidth - window.width).coerceAtLeast(0), (limits.maxHeight - window.height).coerceAtLeast(0))
            val place = inside(moved ?: saved?.let { IntOffset((it.x * room.width).roundToInt(), (it.y * room.height).roundToInt()) } ?: home(room), room)
            layout(limits.maxWidth, limits.maxHeight) {
                free = room
                at = place
                window.place(place)
            }
        }.pointerInput(name) {
            detectTapGestures(onDoubleTap = {
                moved = null
                model.change { it.copy(places = it.places - name) }
            })
        }.pointerInput(name) {
            var exact = Offset.Zero
            val save = {
                val last = moved ?: at
                val place = Place(last.x / free.width.coerceAtLeast(1).toFloat(), last.y / free.height.coerceAtLeast(1).toFloat())
                model.change { it.copy(places = it.places + (name to place)) }
            }
            detectDragGestures(onDragStart = { exact = at.toOffset() }, onDragEnd = save, onDragCancel = save) { change, by ->
                change.consume()
                exact += by
                moved = inside(exact.round(), free)
            }
        },
    ) { content() }
}

/** Decodes the live pictures beside the screen, and skips those that come too fast. */
@Composable
internal fun rememberLive(camera: Camera, scope: Scope?, curve: Curve): State<Live?> = produceState<Live?>(null, camera, scope, curve) {
    val scopes = Scopes()
    var count = 0
    var rate = 0
    var since = TimeSource.Monotonic.markNow()
    camera.frame.collect { frame ->
        if (frame == null) return@collect
        value = withContext(Dispatchers.Default) {
            val picture = runCatching { frame.jpeg.decodeToImageBitmap() }.getOrNull() ?: return@withContext value // a torn JPEG
            count++
            if (since.elapsedNow() > 1.seconds) {
                rate = count
                count = 0
                since = TimeSource.Monotonic.markNow()
            }
            scopes.take(picture)
            val (black, clipped) = scopes.ends(curve)
            Live(picture, frame, scope?.let { scopes.draw(it) }, rate, black, clipped)
        }
    }
}

/** The LUT of the app is for N-Log. One that the user chose applies always. */
@Composable
private fun rememberLut(model: Model, prefs: Prefs, curve: Curve): ImageBitmap? {
    val name = prefs.lut
    val on = Tool.Lut in prefs.tools && (name != null || curve == Curve.NLog)
    val table by produceState<ImageBitmap?>(null, name) {
        value = model.lut(name).let { bitmapOf(it.strip(), it.size * it.size, it.size) }
    }
    return table.takeIf { on }
}

@Composable
internal fun Picture(
    model: Model, camera: Camera, live: State<Live?>, prefs: Prefs, lut: ImageBitmap?, state: CameraState, modifier: Modifier,
) {
    val monitor = remember { Monitor() }
    val now = live.value
    val resting by model.resting.collectAsState()
    if (now == null || resting) return Column(modifier.aspectRatio(16 / 9f), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Words(if (resting) tr("The live picture rests") else tr("Waiting for the live picture"), weight = FontWeight.SemiBold)
        if (resting) Words(tr("The camera saves its battery. Tap to go on"), size = 14, color = Tint.dim)
    }
    val picture = now.picture
    val look = Look(
        lut, state.curve, Tool.FalseColor in prefs.tools,
        prefs.zebra.takeIf { Tool.Zebra in prefs.tools }, prefs.peaking.takeIf { Tool.Peaking in prefs.tools },
    )
    Canvas(
        modifier.aspectRatio(picture.width * prefs.squeeze / picture.height)
            .then(if (state.recording) Modifier.border(2.dp, darkTints.record) else Modifier)
            .semantics { contentDescription = tr("Live picture. Tap to focus") }
            .pointerInput(camera) {
                detectTapGestures { model.act { camera.focusAt(it.x / size.width, it.y / size.height) } }
            },
    ) {
        scale(size.width / picture.width, size.height / picture.height, Offset.Zero) {
            drawRect(ShaderBrush(monitor.shader(picture, look)), size = Size(picture.width.toFloat(), picture.height.toFloat()))
        }
        if (Tool.FrameLines in prefs.tools) frameLines(prefs.frameLines)
        if (Tool.Grid in prefs.tools) grid()
        if (Tool.Level in prefs.tools) now.frame.roll?.let { level(it) }
        for (box in now.frame.boxes) drawRect(
            if (now.frame.inFocus) darkTints.good else darkTints.ink,
            Offset((box.x - box.width / 2) * size.width, (box.y - box.height / 2) * size.height),
            Size(box.width * size.width, box.height * size.height), style = Stroke(1.6.dp.toPx()),
        )
    }
}

private fun DrawScope.frameLines(ratio: Float) {
    val wider = ratio > size.width / size.height
    val inner = if (wider) Size(size.width, size.width / ratio) else Size(size.height * ratio, size.height)
    val corner = Offset((size.width - inner.width) / 2, (size.height - inner.height) / 2)
    val mask = Color.Black.copy(alpha = 0.55f)
    val bar = if (wider) Size(size.width, corner.y) else Size(corner.x, size.height)
    drawRect(mask, size = bar)
    drawRect(mask, if (wider) Offset(0f, corner.y + inner.height) else Offset(corner.x + inner.width, 0f), bar)
    drawRect(darkTints.ink.copy(alpha = 0.8f), corner, inner, style = Stroke(1.dp.toPx()))
}

private fun DrawScope.grid() {
    val color = Color.White.copy(alpha = 0.35f)
    for (part in 1..2) {
        drawLine(color, Offset(size.width * part / 3, 0f), Offset(size.width * part / 3, size.height), 1.dp.toPx())
        drawLine(color, Offset(0f, size.height * part / 3), Offset(size.width, size.height * part / 3), 1.dp.toPx())
    }
}

/** The line stays with the horizon. The short marks are the camera. */
private fun DrawScope.level(roll: Float) {
    val color = if (abs(roll) < 0.5f) darkTints.good else darkTints.accent
    val inside = 46.dp.toPx()
    val outside = 110.dp.toPx()
    val mark = { ink: Color, from: Offset, to: Offset -> // with an edge, for bright pictures
        drawLine(Color.Black.copy(alpha = 0.5f), from, to, 4.dp.toPx())
        drawLine(ink, from, to, 2.dp.toPx())
    }
    for (side in listOf(-1, 1)) {
        mark(darkTints.ink, center + Offset(side * (outside + 4.dp.toPx()), 0f), center + Offset(side * (outside + 16.dp.toPx()), 0f))
        rotate(-roll) { mark(color, center + Offset(side * inside, 0f), center + Offset(side * outside, 0f)) }
    }
}

/** Each tool with what it does now. Yellow is on. */
@Composable
private fun Tools(model: Model, prefs: Prefs, inOneRow: Int) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    for (row in Tool.entries.chunked(inOneRow)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (tool in row) {
            val on = tool in prefs.tools
            Column(
                Modifier.weight(1f).tap(role = Role.Checkbox) { model.change { it.copy(tools = if (on) it.tools - tool else it.tools + tool) } }
                    .semantics { selected = on }.glass(12.dp, if (on) Tint.accent else Tint.edge).height(44.dp).padding(horizontal = 3.dp),
                Arrangement.Center, Alignment.CenterHorizontally,
            ) {
                Words(tr(tool.title), size = 12, weight = FontWeight.SemiBold, color = if (on) Tint.accent else Tint.ink, lines = 1, shrink = true)
                Words(if (on) prefs.about(tool) else tr("Off"), size = 10, color = Tint.dimOnGlass, lines = 1)
            }
        }
        repeat(inOneRow - row.size) { Box(Modifier.weight(1f)) }
    }
}

private fun Prefs.about(tool: Tool) = when (tool) {
    Tool.Lut -> lut?.substringBeforeLast('.') ?: "N-Log"
    Tool.Zebra -> "$zebra%"
    Tool.Peaking -> tr(peakingNames[peaking - 1])
    Tool.Scope -> tr(scope.title)
    Tool.FrameLines -> frameRatios.nameOf(frameLines)
    Tool.FalseColor, Tool.Grid, Tool.Level, Tool.Sound, Tool.Info -> tr("On")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusLine(state: CameraState, live: State<Live?>, info: Boolean) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (state.recording) RecordTime(live.value?.frame?.recordLeft)
    if (info) Row(Modifier.glass(12.dp).padding(horizontal = 10.dp, vertical = 4.dp), Arrangement.spacedBy(9.dp)) {
        for (setting in listOf(Setting.FrameSize, Setting.FileType, Setting.Tone, Setting.ImageArea)) state.label(setting)?.let {
            val tone = setting == Setting.Tone && state.curve != Curve.Rec709
            Words(label(it), Modifier.alignByBaseline(), size = 12, lines = 1, weight = FontWeight.Medium, color = if (tone) Tint.accent else Tint.ink)
        }
    }
}

@Composable
private fun RecordTime(left: Int?) {
    val start = remember { TimeSource.Monotonic.markNow() }
    val seconds by produceState(0) {
        while (true) {
            value = start.elapsedNow().inWholeSeconds.toInt()
            delay(0.2.seconds)
        }
    }
    Row(
        Modifier.clip(CircleShape).background(Tint.record).padding(horizontal = 10.dp, vertical = 4.dp),
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
    ) {
        Dot(Color.White)
        Words(clock(seconds), size = 13, color = Color.White, weight = FontWeight.SemiBold)
        if (left != null) Words(tr("%1 left", clock(left)), size = 12, color = Color.White)
    }
}

private fun clock(seconds: Int): String {
    fun two(number: Int) = number.toString().padStart(2, '0')
    return (if (seconds >= 3600) "${seconds / 3600}:" else "") + "${two(seconds / 60 % 60)}:${two(seconds % 60)}"
}

@Composable
private fun ScopeView(live: State<Live?>, ground: Color, modifier: Modifier) {
    val scope = live.value?.scope ?: return
    Box(modifier.glass(12.dp, back = ground)) {
        Canvas(Modifier.fillMaxSize()) {
            for (quarter in 1..3) drawLine(Color.White.copy(alpha = 0.14f), Offset(0f, size.height * quarter / 4), Offset(size.width, size.height * quarter / 4))
        }
        Image(scope, tr("Scope of the picture"), Modifier.fillMaxSize().padding(vertical = 3.dp), contentScale = ContentScale.FillBounds)
    }
}

/** Two bars from below, green, then orange, and a line at the peak. */
@Composable
private fun Sound(live: State<Live?>, ground: Color, modifier: Modifier) {
    val sound = live.value?.frame?.sound ?: return
    Canvas(modifier.glass(8.dp, back = ground).padding(5.dp).semantics { contentDescription = tr("Sound level") }) {
        val wide = size.width * 0.42f
        for (side in 0..1) {
            val x = if (side == 0) 0f else size.width - wide
            val steps = 14
            for (step in 0 until steps) if (sound[side] * steps > step) drawRect(
                if (step >= 12) darkTints.record else if (step >= 10) darkTints.accent else darkTints.good,
                Offset(x, size.height * (steps - 1 - step) / steps + 1), Size(wide, size.height / steps - 2),
            )
            val peak = size.height * (1 - sound[2 + side])
            drawRect(darkTints.ink, Offset(x, peak), Size(wide, 1.6.dp.toPx()))
        }
    }
}

@Composable
private fun FalseColorKey() = Row(
    Modifier.glass(12.dp).padding(horizontal = 10.dp, vertical = 5.dp), Arrangement.spacedBy(10.dp),
) {
    for ((color, name) in falseColorKey) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(color)
        Words(name, size = 11, lines = 1)
    }
}

/** A dial opens above the values, and a menu at the value. */
@Composable
private fun Values(state: CameraState, open: Setting?, onDial: (Setting) -> Unit, onPick: (Setting, Choice) -> Unit) {
    for (setting in shown) {
        val value = state.settings[setting] ?: continue
        if (setting == Setting.Kelvin && state.label(Setting.WhiteBalance) != "Color temperature") continue
        val words = if (value.current.label == "Color temperature") "Kelvin" else value.current.label
        val now = if (setting == Setting.Iso) state.isoNow?.let { " $it" }.orEmpty() else ""
        ValueBox(label(words) + now, label(names[setting] ?: setting.title), setting == open, Modifier.choose(setting, value, state.tuning.isNotEmpty(), { onDial(setting) }) { onPick(setting, it) }, value.writable, fontOf(setting))
    }
}

/** The exposure meter of the camera, from 3 stops too dark to 3 too bright. Beside it is how much of the picture is black, and how much is clipped. */
@Composable
private fun Meter(state: CameraState, live: State<Live?>, modifier: Modifier) {
    var meters by remember(state.label(Setting.Mode)) { mutableStateOf(false) } // it stays until the mode changes, because what comes and goes moves all around it
    LaunchedEffect(state.meter != null, meters) { if (state.meter != null) meters = true }
    if (!meters) return
    Row(modifier.fillMaxWidth().glass(12.dp, back = Tint.darkGlass).height(34.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        val black by remember(live) { derivedStateOf { live.value?.black ?: 0 } }
        val clipped by remember(live) { derivedStateOf { live.value?.clipped ?: 0 } }
        val side = @Composable { percent: Int, name: String, color: Color ->
            Column(Modifier.width(66.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (percent > 0) {
                    Words("$percent%", size = 12, weight = FontWeight.SemiBold, lines = 1, color = color)
                    Words(name, size = 10, lines = 1, color = color)
                }
            }
        }
        val tint = Tint
        val text = rememberTextMeasurer()
        val numbers = remember(text) { (-3..3).associateWith { text.measure(stops(it.toDouble()).dropLast(2), wordStyle(9, FontWeight.Medium, null)) } }
        side(black, tr("black"), if (tint === lightTints) Color(0xFF6A3DC8) else Color(0xFFB894FF))
        Canvas(
            Modifier.weight(1f).fillMaxHeight().semantics {
                contentDescription = tr("Exposure meter")
                stateDescription = state.meter?.let { stops(it.toDouble()) } ?: "--"
            },
        ) {
            val one = (size.width - 18.dp.toPx()) / 6
            val bottom = size.height - 5.dp.toPx()
            fun place(stops: Float) = center.x + stops * one
            for (third in -9..9) {
                val long = if (third == 0) 9.dp else if (third % 3 == 0) 7.dp else 3.5.dp
                drawLine(tint.ink.copy(alpha = if (third % 3 == 0) 0.9f else 0.5f), Offset(place(third / 3f), bottom - long.toPx()), Offset(place(third / 3f), bottom), 1.2.dp.toPx())
            }
            for ((stops, number) in numbers) drawText(number, tint.dimOnGlass, Offset(place(stops.toFloat()) - number.size.width / 2, 2.dp.toPx()))
            val meter = state.meter ?: return@Canvas
            val right = abs(meter) < 1 / 6f
            val color = if (right) tint.good else tint.accent
            val end = place(meter.coerceIn(-3f, 3f))
            val line = 4.dp.toPx()
            drawLine(color, Offset(if (right) center.x - line else center.x, bottom), Offset(if (right) center.x + line else end, bottom), line)
            if (abs(meter) > 3) Path().apply { // it goes on
                val way = if (meter > 0) line else -line
                moveTo(end, bottom - line * 1.4f)
                lineTo(end + way * 1.8f, bottom)
                lineTo(end, bottom + line * 1.4f)
            }.let { drawPath(it, color) }
        }
        side(clipped, tr("clipped"), tint.record)
    }
}

/** Shorter names, because all values share one line. */
private val names = mapOf(
    Setting.Compensation to "EV", Setting.WhiteBalance to "WB", Setting.Kelvin to "Temp.",
    Setting.Look to "Picture", Setting.FocusMode to "Focus", Setting.Release to "Release",
)

@Composable
private fun CameraFacts(model: Model, camera: Camera, state: CameraState, live: State<Live?>) {
    camera.plate?.let { Lettering(it, camera.name, 11.dp) } ?: Words(camera.name, size = 17, weight = FontWeight.Bold, lines = 1)
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        val resting by model.resting.collectAsState()
        val rate = live.value?.rate ?: 0
        Dot(if (resting) Tint.dim else if (rate >= 15) Tint.good else if (rate > 0) Tint.accent else Tint.record, 7.dp)
        Words(if (resting) tr("Resting") else tr("%1 fps", rate), size = 12, color = Tint.dim, lines = 1)
    }
    state.battery?.let { Battery(it) }
}

@Composable
private fun Battery(percent: Int) = Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
    val tint = Tint
    Canvas(Modifier.size(24.dp, 11.dp).semantics { contentDescription = tr("Battery") }) {
        val one = 1.dp.toPx()
        val case = Size(size.width - 2.5f * one, size.height)
        drawRoundRect(tint.dim, Offset(one / 2, one / 2), Size(case.width - one, case.height - one), CornerRadius(3 * one), style = Stroke(one))
        drawRoundRect(tint.dim, Offset(size.width - 1.5f * one, size.height * 0.33f), Size(1.5f * one, size.height * 0.34f), CornerRadius(one))
        val color = if (percent <= 15) tint.record else tint.ink
        drawRoundRect(color, Offset(2 * one, 2 * one), Size((case.width - 4 * one) * percent / 100, case.height - 4 * one), CornerRadius(1.5f * one))
    }
    Words("$percent%", size = 12, color = Tint.dim, lines = 1)
}

@Composable
private fun Shots(state: CameraState, modifier: Modifier) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    if (!state.video) state.shotsLeft?.let {
        Words("$it", size = 15, weight = FontWeight.SemiBold)
        Words(tr("shots left"), size = 11, color = Tint.dim)
    }
}

/** Goes closer to the focus point with each tap, and then back to the whole picture. */
@Composable
private fun Magnifier(model: Model, camera: Camera, state: CameraState, live: State<Live?>) {
    if (state.zooms == 0) return
    val zoom = (live.value?.frame?.zoom ?: 1f).roundToInt()
    Box(
        Modifier.tap { model.act { camera.zoom((state.zoom + 1) % (state.zooms + 1)) } }.size(44.dp).glass(22.dp, if (zoom > 1) Tint.accent else Tint.edge)
            .semantics { contentDescription = tr("Magnify at the focus point") },
        Alignment.Center,
    ) { Words("$zoom×", size = 14, weight = FontWeight.Bold, color = if (zoom > 1) Tint.accent else Tint.ink) }
}

/** With each tap, the shutter button waits longer, and then not at all. */
@Composable
private fun SelfTimer(model: Model, prefs: Prefs) {
    val times = listOf(0, 2, 5, 10)
    val on = prefs.timer > 0
    Box(
        Modifier.tap { model.change { it.copy(timer = times[(times.indexOf(it.timer) + 1) % times.size]) } }.size(44.dp).glass(22.dp, if (on) Tint.accent else Tint.edge)
            .semantics { contentDescription = tr("Self-timer") },
        Alignment.Center,
    ) { if (on) Words("${prefs.timer} s", size = 14, weight = FontWeight.Bold, color = Tint.accent) else Glyph(Icons.timer, null, size = 23.dp) }
}

/**
 * Red for video, and square while it records. White for photos, or black on a light page. In a continuous release mode it works for as long as it is down.
 * The ring runs down counterclockwise, with the seconds inside: the self-timer, and then the time of a long exposure.
 */
@Composable
private fun Release(model: Model, camera: Camera, state: CameraState, prefs: Prefs) {
    var busy by remember { mutableStateOf(false) }
    val held = remember { MutableStateFlow(false) }
    var waits by remember { mutableStateOf<Countdown?>(null) }
    val timer = prefs.timer > 0 && !state.recording
    val name = if (waits != null) tr("Stop the self-timer") else if (state.continuous && !timer) tr("Hold to take photos") else if (!state.video) tr("Take a photo") else if (state.recording) tr("Stop recording") else tr("Record")
    val run = {
        busy = true
        model.act {
            try {
                if (state.video) camera.record(!state.recording) else camera.takePhoto(held)
            } finally {
                busy = false
            }
        }
    }
    waits?.let {
        LaunchedEffect(it) {
            while (it.left > 0) delay(20.milliseconds)
            waits = null
            run()
        }
    }
    val tap = { if (waits != null) waits = null else if (timer) waits = Countdown(prefs.timer.seconds, TimeSource.Monotonic.markNow()) else run() }
    val press = if (!state.continuous || timer) Modifier.clickable(null, null, !busy, role = Role.Button) { tap() } else Modifier.pointerInput(camera) {
        awaitEachGesture {
            awaitFirstDown()
            if (busy) return@awaitEachGesture
            held.value = true
            run()
            try {
                do { val down = awaitPointerEvent().changes.any { it.pressed } } while (down) // also when the finger slides off
            } finally {
                held.value = false
            }
        }
    }
    val tint = Tint
    val counts = waits ?: state.exposes
    val left by produceState(1f, counts) {
        value = 1f
        while (counts != null && value > 0) withFrameNanos { value = counts.left }
    }
    val seconds by remember(counts) { derivedStateOf { if (counts == null) 0 else ceil(left * counts.time.inWholeMilliseconds / 1000).toInt() } }
    val inner by animateDpAsState(if (state.recording) 30.dp else 62.dp, spring(0.75f, Spring.StiffnessMedium))
    val round by animateDpAsState(if (state.recording) 7.dp else 31.dp, spring(0.75f, Spring.StiffnessMedium))
    Box(
        Modifier.size(76.dp).drawBehind {
            fun ring(color: Color, part: Float, wide: Float) = drawArc(
                color, -90f, 360 * part, false, Offset(wide / 2, wide / 2), Size(size.width - wide, size.height - wide), style = Stroke(wide),
            )
            ring(if (counts == null) tint.ink else tint.line, 1f, 3.5.dp.toPx())
            if (counts != null) ring(tint.accent, left, 5.dp.toPx())
        }.clip(CircleShape).then(press).semantics { contentDescription = name },
        Alignment.Center,
    ) {
        Box(Modifier.size(inner).clip(RoundedCornerShape(round)).background(if (state.video) Tint.record else if (busy) Tint.dim else Tint.ink))
        if (seconds > 0) Words("$seconds", size = 26, weight = FontWeight.Bold, color = if (state.video) Color.White else Tint.back)
    }
}
