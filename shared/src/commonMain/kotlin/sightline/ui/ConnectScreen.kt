package sightline.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import sightline.camera.Camera
import sightline.rememberCameraLocation

@Composable
fun ConnectScreen(model: Model, link: Link) = when (link) {
    is Link.On -> Page(link.camera.name, { About(model, link.camera, link.host) }, {
        Wishes(model, link.camera)
        Location()
    })
    is Link.Pairing -> Page("Connect", { Pairing(model, link) }, { Steps() })
    is Link.Working -> Page("Connect", {
        Group {
            Line(link.what)
            Line("Cancel", Modifier.tap { model.disconnect() }, color = Tint.record)
        }
    }, { Steps() })
    Link.Off -> Page("Connect", {
        Find(model)
        Location()
    }, { Steps() })
}

@Composable
private fun Find(model: Model) {
    val prefs by model.prefs.collectAsState()
    val found by model.found.collectAsState()
    val searching by model.searching.collectAsState()
    val address = rememberTextFieldState()
    val names = prefs.cameras.associate { it.host to it.name }
    val before = prefs.cameras.filter { it.host !in found }
    if (found.isNotEmpty() || before.isNotEmpty()) Group("Cameras") {
        for (host in found) CameraLine(names[host] ?: "Camera", host, "Found") { model.connectTo(host) }
        for (camera in before) CameraLine(camera.name, camera.host, "Used before") { model.connectTo(camera.host) }
    }
    Push(if (searching) "Looking for cameras" else "Find cameras", Modifier.fillMaxWidth(), Weight.Main, enabled = !searching) { model.search() }
    Group("Address") {
        val connect = { if (address.text.isNotBlank()) model.connectTo(address.text.trim().toString()) }
        BasicTextField(
            address, Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = TextStyle(color = Tint.ink, fontSize = 16.sp), cursorBrush = SolidColor(Tint.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Go),
            onKeyboardAction = { connect() },
            decorator = { field ->
                Row(Modifier.heightIn(min = 50.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (address.text.isEmpty()) Words("192.168.1.10", color = Tint.thumb, lines = 1)
                        field()
                    }
                    if (address.text.isNotBlank()) WordButton("Connect") { connect() }
                }
            },
        )
    }
}

@Composable
private fun CameraLine(name: String, host: String, about: String, onClick: () -> Unit) = Line(name, Modifier.tap(onClick = onClick), host) {
    Words(about, size = 15, color = if (about == "Found") Tint.good else Tint.dim)
    Glyph(Icons.forward, null, size = 16.dp, color = Tint.thumb)
}

@Composable
private fun Pairing(model: Model, link: Link.Pairing) {
    val code = link.question.code
    Group(about = "The camera asks only once. It remembers this phone after that.") {
        Line(if (code != null) "Does the camera show this code?" else "Does the camera show a code?")
        if (code != null) Words(
            code.toList().joinToString(" "), Modifier.padding(start = 16.dp, bottom = 12.dp), size = 44, color = Tint.accent, weight = FontWeight.SemiBold,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Push("No", Modifier.weight(1f)) { model.answerPairing(link, false) }
        Push(if (code != null) "Same code" else "Yes, continue", Modifier.weight(1f), Weight.Main) { model.answerPairing(link, true) }
    }
}

@Composable
private fun About(model: Model, camera: Camera, host: String) {
    val state by camera.state.collectAsState()
    Group {
        Line("Connected", start = { Dot(Tint.good, 10.dp) }) { Words(host, color = Tint.dim) }
        state.battery?.let { Line("Battery") { Words("$it%", color = if (it <= 15) Tint.record else Tint.dim) } }
        state.shotsLeft?.let { Line("Shots left") { Words("$it", color = Tint.dim) } }
        Line("Firmware") { Words(camera.firmware, color = Tint.dim) }
    }
    Group { Line("Disconnect", Modifier.tap { model.disconnect() }, color = Tint.record) }
}

@Composable
private fun Wishes(model: Model, camera: Camera) {
    val state by camera.state.collectAsState()
    val prefs by model.prefs.collectAsState()
    Group(about = "Off: the dials of the camera decide. On: they do nothing until you turn this off.") {
        SwitchLine("The phone sets the exposure", null, state.phoneHasDials, enabled = !state.recording) { model.act { camera.takeDials(it) } }
    }
    Group(about = "What you give stars on the camera comes to this phone. Live view waits meanwhile.") {
        SwitchLine("Get rated photos automatically", null, prefs.getMarked) { on -> model.change { it.copy(getMarked = on) } }
    }
}

/** The phone as the GPS of the camera, while the app does not use the camera. */
@Composable
private fun Location() {
    val control = rememberCameraLocation() ?: return
    val now = control.now
    Group("Location", "While this app does not use the camera, the phone tells it over Bluetooth where you are. The camera writes the place into each photo.") {
        SwitchLine("Location for photos", now.what.takeIf { now.on && it.isNotEmpty() }, now.on, onChange = control.turn)
        if (now.on) Line(
            if (now.camera == null) "Pair with a camera" else "Pair again", Modifier.tap(onClick = control.pair), color = Tint.accent,
            about = "First on the camera: Network menu, Connect to smart device, Pairing (Bluetooth), Start pairing",
        )
    }
}

@Composable
private fun Steps() = Group("The first time with a Nikon", "Later, choose the same profile on the camera, and tap the camera here.") {
    val steps = listOf(
        "Put the phone and the camera in one network. Outdoors, turn on the hotspot of the phone. On an iPhone, also turn on Maximize Compatibility there.",
        "On the camera: Network menu, Connect to computer, Network settings, Create profile. Search for the Wi-Fi network and choose yours.",
        "In the same menu, set Connection type to Camera control.",
        "Tap Find cameras here, and choose the camera. Compare the code, and press OK on the camera.",
    )
    steps.forEachIndexed { index, step ->
        Row(Modifier.fillMaxWidth().line().padding(horizontal = 16.dp, vertical = 11.dp)) {
            Words("${index + 1}", Modifier.width(26.dp), size = 15, color = Tint.accent, weight = FontWeight.SemiBold)
            Words(step, Modifier.weight(1f), size = 15)
        }
    }
}
