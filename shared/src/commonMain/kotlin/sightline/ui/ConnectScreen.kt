package sightline.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sightline.Link
import sightline.Model
import sightline.SavedCamera
import sightline.brands
import sightline.camera.Camera
import sightline.rememberCameraLocation
import sightline.tr

@Composable
fun ConnectScreen(model: Model, link: Link) {
    var doomed by remember { mutableStateOf<SavedCamera?>(null) }
    when (link) {
        is Link.On -> Page(link.camera.name, link.camera.plate, { About(model, link.camera, link.host) { doomed = SavedCamera(link.host, link.camera.name) } }, {
            Wishes(model, link.camera)
            Location()
        })
        is Link.Pairing -> Page(tr("Connect"), null, { Pairing(model, link) }, { Steps() })
        is Link.Working -> Page(tr("Connect"), null, {
            Group {
                Line(link.what)
                Line(tr("Cancel"), Modifier.tap { model.disconnect() }, color = Tint.record)
            }
        }, { Steps() })
        Link.Off -> Page(tr("Connect"), null, {
            Find(model) { doomed = it }
            Location()
        }, { Steps() })
    }
    doomed?.let { camera ->
        Ask(tr("Forget %1?", camera.name), tr("It goes off the list. The camera still knows this phone, until you delete the profile there."), { doomed = null }) { width ->
            Push(tr("Forget"), width, Weight.Danger) {
                model.forget(camera)
                doomed = null
            }
        }
    }
}

@Composable
private fun Find(model: Model, onForget: (SavedCamera) -> Unit) {
    val prefs by model.prefs.collectAsState()
    val found by model.found.collectAsState()
    val searching by model.searching.collectAsState()
    val address = rememberTextFieldState()
    val saved = prefs.cameras.associateBy { it.host }
    val before = prefs.cameras.filter { it.host !in found }
    if (found.isNotEmpty() || before.isNotEmpty()) Group(tr("Cameras")) {
        for (host in found) CameraLine(saved[host] ?: SavedCamera(host, tr("Camera")), true, onForget.takeIf { host in saved }) { model.connectTo(host) }
        for (camera in before) CameraLine(camera, false, onForget) { model.connectTo(camera.host) }
    }
    Push(if (searching) tr("Looking for cameras") else tr("Find cameras"), Modifier.fillMaxWidth(), Weight.Main, enabled = !searching) { model.search() }
    Group(tr("Address")) {
        val connect = { if (address.text.isNotBlank()) model.connectTo(address.text.trim().toString()) }
        BasicTextField(
            address, Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = TextStyle(color = Tint.ink, fontSize = 16.sp), cursorBrush = SolidColor(Tint.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Go),
            onKeyboardAction = { connect() },
            decorator = { field ->
                Row(Modifier.heightIn(min = 50.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (address.text.isEmpty()) Words("192.168.1.10", color = Tint.faint, lines = 1)
                        field()
                    }
                    if (address.text.isNotBlank()) WordButton(tr("Connect")) { connect() }
                }
            },
        )
    }
}

@Composable
private fun CameraLine(camera: SavedCamera, answers: Boolean, onForget: ((SavedCamera) -> Unit)?, onClick: () -> Unit) =
    Line(camera.name, Modifier.tap(onClick = onClick), camera.host) {
        Words(tr(if (answers) "Found" else "Used before"), size = 15, color = if (answers) Tint.good else Tint.dim)
        if (onForget == null) Glyph(Icons.forward, null, size = 16.dp, color = Tint.faint)
        else Box(Modifier.tap { onForget(camera) }.size(40.dp), Alignment.Center) { Glyph(Icons.trash, tr("Forget %1", camera.name), size = 19.dp, color = Tint.dim) }
    }

@Composable
private fun Pairing(model: Model, link: Link.Pairing) {
    val code = link.question.code
    Group(about = tr("The camera asks only once. It remembers this phone after that.")) {
        Line(tr(if (code != null) "Does the %1 show this code?" else "Does the %1 show a code?", link.question.camera), about = link.host)
        if (code != null) Words(
            code.toList().joinToString(" "), Modifier.padding(start = 16.dp, bottom = 12.dp), size = 44, color = Tint.accent, weight = FontWeight.SemiBold,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Push(tr("No"), Modifier.weight(1f)) { model.answerPairing(link, false) }
        Push(if (code != null) tr("Same code") else tr("Yes, continue"), Modifier.weight(1f), Weight.Main) { model.answerPairing(link, true) }
    }
}

@Composable
private fun About(model: Model, camera: Camera, host: String, onForget: () -> Unit) {
    val state by camera.state.collectAsState()
    Group {
        Line(tr("Connected"), start = { Dot(Tint.good, 10.dp) }) { Words(host, color = Tint.dim) }
        state.battery?.let { Line(tr("Battery")) { Words("$it%", color = if (it <= 15) Tint.record else Tint.dim) } }
        state.shotsLeft?.let { Line(tr("Shots left")) { Words("$it", color = Tint.dim) } }
        Line(tr("Firmware")) { Words(camera.firmware, color = Tint.dim) }
    }
    Group {
        Line(tr("Disconnect"), Modifier.tap { model.disconnect() }, color = Tint.record)
        Line(tr("Forget this camera"), Modifier.tap(onClick = onForget), color = Tint.record)
    }
}

@Composable
private fun Wishes(model: Model, camera: Camera) {
    val state by camera.state.collectAsState()
    val prefs by model.prefs.collectAsState()
    if (state.dialsDecide || state.phoneHasDials) Group(about = tr("Off: the dials of the camera decide. On: they do nothing until you turn this off.")) {
        SwitchLine(tr("The phone sets the exposure"), null, state.phoneHasDials, enabled = !state.recording) { model.act { camera.takeDials(it) } }
    }
    Group(about = tr("What you give stars on the camera comes to this phone. Live view waits meanwhile.")) {
        SwitchLine(tr("Get rated photos automatically"), null, prefs.getMarked) { on -> model.change { it.copy(getMarked = on) } }
    }
}

/** The phone as the GPS of the camera, while the app does not use the camera. */
@Composable
private fun Location() {
    val control = rememberCameraLocation() ?: return
    val now = control.now
    Group(tr("Location"), tr("While this app does not use the camera, the phone tells it over Bluetooth where you are. The camera writes the place into each photo.")) {
        SwitchLine(tr("Location for photos"), now.what().takeIf { now.on && it.isNotEmpty() }, now.on, onChange = control.turn)
        if (now.on) Line(
            if (now.camera == null) tr("Pair with a camera") else tr("Pair again"), Modifier.tap(onClick = control.pair), color = Tint.accent,
            about = tr("First on the camera: Network menu, Connect to smart device, Pairing (Bluetooth), Start pairing"),
        )
    }
}

@Composable
private fun Steps() = Group(tr("The first time"), tr("Later, choose the same connection on the camera, and tap the camera here.")) {
    var brand by rememberSaveable { mutableStateOf(0) }
    Segments(brands.indices.toList(), brand, { brands[it].name }, Modifier.fillMaxWidth().padding(12.dp)) { brand = it }
    brands[brand].firstTime.forEachIndexed { index, step ->
        Row(Modifier.fillMaxWidth().line().padding(horizontal = 16.dp, vertical = 11.dp)) {
            Words("${index + 1}", Modifier.width(26.dp), size = 15, color = Tint.accent, weight = FontWeight.SemiBold)
            Words(tr(step), Modifier.weight(1f), size = 15)
        }
    }
}
