package sightline.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.name
import sightline.Appearance
import sightline.COMMIT
import sightline.HOME
import sightline.Model
import sightline.Prefs
import sightline.VERSION
import sightline.camera.LiveQuality
import sightline.camera.Plate
import sightline.languages
import sightline.picture.Scope
import sightline.tr

val frameRatios = listOf("2.39:1" to 2.39f, "2:1" to 2f, "1.85:1" to 1.85f, "16:9" to 16 / 9f, "4:5" to 0.8f, "1:1" to 1f, "9:16" to 9 / 16f)
val peakingNames = listOf("Low", "Medium", "High")
private val lenses = listOf("Off" to 1f, "1.33×" to 1.33f, "1.5×" to 1.5f, "1.6×" to 1.6f, "1.8×" to 1.8f, "2×" to 2f)
private val rests = listOf("After 1 minute" to 1f, "After 2 minutes" to 2f, "After 5 minutes" to 5f, "After 10 minutes" to 10f, "Never" to 0f)
private const val OWN_LUT = "N-Log to Rec.709"

@Composable
fun SettingsScreen(model: Model) = Page(tr("Settings"), null, { Picture(model) }, { Framing(model); About() })

/** A title, or the lettering of a camera in place of it, and below it one or two columns of groups. */
@Composable
fun Page(title: String, plate: Plate?, vararg columns: @Composable () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth > 680.dp
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(14.dp)) {
        if (plate == null) Title(title, Modifier.padding(start = 4.dp)) else Lettering(plate, title, 22.dp, Modifier.padding(start = 4.dp, top = 7.dp, bottom = 3.dp))
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (column in columns) Column(Modifier.weight(1f), Arrangement.spacedBy(18.dp)) { column() }
        } else Column(verticalArrangement = Arrangement.spacedBy(18.dp)) { for (column in columns) column() }
    }
}

@Composable
private fun Picture(model: Model) {
    val prefs by model.prefs.collectAsState()
    val picker = rememberFilePickerLauncher { file -> if (file != null) model.addLut(file, file.name) }
    Group(tr("Appearance"), tr("The photos and the editor stay dark, because a bright frame changes how the eye sees a picture. Night shows all in dark red, also the pictures, so that your eyes see the stars.")) {
        val system = tr("System")
        MenuLine(tr("Language"), languages[prefs.language] ?: system) {
            pick(model, listOf(null) + languages.keys, prefs.language, { languages[it] ?: system }) { copy(language = it) }
        }
        MenuLine(tr("Colors"), tr(prefs.appearance.title)) { pick(model, Appearance.entries, prefs.appearance, { tr(it.title) }) { copy(appearance = it) } }
    }
    Group(tr("Color"), tr("The LUT of Sightline turns N-Log into Rec.709. Your own .cube file applies to all pictures.")) {
        MenuLine(tr("LUT"), prefs.lut ?: OWN_LUT) {
            listOf(MenuItem(OWN_LUT, prefs.lut == null) { model.change { it.copy(lut = null) } }) +
                listOfNotNull(prefs.lut?.let { MenuItem(it, true) {} }) +
                MenuItem(tr("Choose a .cube file"), false) { picker.launch() }
        }
    }
    Group(tr("Exposure and focus"), tr("The zebra counts in percent of the signal of the camera, before the LUT. The exposure meter is there while the camera meters, for example in mode M.")) {
        MenuLine(tr("Zebra starts at"), "${prefs.zebra}%") { pick(model, listOf(60, 70, 80, 90, 95, 100), prefs.zebra, { "$it%" }) { copy(zebra = it) } }
        Line(tr("Peaking")) {
            Segments(listOf(1, 2, 3), prefs.peaking, { tr(peakingNames[it - 1]) }, Modifier.width(210.dp)) { level -> model.change { it.copy(peaking = level) } }
        }
        SwitchLine(tr("Exposure meter"), null, prefs.meter) { on -> model.change { it.copy(meter = on) } }
        MenuLine(tr("Scope"), tr(prefs.scope.title)) { pick(model, Scope.entries, prefs.scope, { tr(it.title) }) { copy(scope = it) } }
    }
}

@Composable
private fun Framing(model: Model) {
    val prefs by model.prefs.collectAsState()
    Group(tr("Framing"), tr("An anamorphic lens stretches the live picture. The files stay as they are.")) {
        MenuLine(tr("Frame lines"), frameRatios.nameOf(prefs.frameLines)) { pick(model, frameRatios.map { it.second }, prefs.frameLines, frameRatios::nameOf) { copy(frameLines = it) } }
        MenuLine(tr("Anamorphic lens"), lenses.nameOf(prefs.squeeze)) { pick(model, lenses.map { it.second }, prefs.squeeze, lenses::nameOf) { copy(squeeze = it) } }
    }
    Group(tr("Battery"), tr("Without a touch, the live picture stops, and the camera can go to standby. Recording and copying go on.")) {
        MenuLine(tr("The live picture rests"), rests.nameOf(prefs.restAfter.toFloat())) { pick(model, rests.map { it.second.toInt() }, prefs.restAfter, { rests.nameOf(it.toFloat()) }) { copy(restAfter = it) } }
    }
    Group(tr("Live picture"), tr("Less detail gives more pictures a second on a weak link. It changes only while the camera does not record.")) {
        Line(tr("Detail")) {
            Segments(LiveQuality.entries, prefs.quality, { tr(it.title) }, Modifier.width(210.dp)) { quality -> model.change { it.copy(quality = quality) } }
        }
    }
}

@Composable
private fun About() {
    val web = LocalUriHandler.current
    Group(tr("About Sightline")) {
        Line(tr("Version")) { Words(VERSION, color = Tint.dim) }
        if (COMMIT.isNotEmpty()) Line(tr("Commit")) { Words(COMMIT, color = Tint.dim) }
        Line(tr("Sightline on GitHub"), Modifier.tap { web.openUri(HOME) }, color = Tint.accent)
    }
}

fun List<Pair<String, Float>>.nameOf(value: Float) = find { it.second == value }?.first?.let { tr(it) }.orEmpty()

private fun <T> pick(model: Model, all: List<T>, now: T, name: (T) -> String, change: Prefs.(T) -> Prefs) =
    all.map { one -> MenuItem(name(one), one == now) { model.change { it.change(one) } } }
