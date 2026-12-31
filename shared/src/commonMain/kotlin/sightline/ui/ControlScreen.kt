package sightline.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import sightline.Model
import sightline.Screen
import sightline.camera.Camera
import sightline.camera.CameraState
import sightline.camera.Choice
import sightline.camera.Setting
import sightline.camera.SettingState

/** These are scales, so they get the dial. The Picture Control has some scales. The others are names, and get a menu. */
private val scales = setOf(Setting.Aperture, Setting.Shutter, Setting.Iso, Setting.Compensation, Setting.Kelvin, Setting.PictureControl)

/** Opens the dial or the menu of a setting. */
@Composable
fun Modifier.choose(setting: Setting, state: SettingState, onDial: () -> Unit, onPick: (Choice) -> Unit) =
    if (setting in scales) tap(state.writable, onClick = onDial)
    else menu(state.writable) { state.choices.map { MenuItem(it.label, it == state.current) { onPick(it) } } }

@Composable
fun ControlScreen(model: Model, camera: Camera) {
    val state by camera.state.collectAsState()
    var open by remember { mutableStateOf<Setting?>(null) }
    val set: (Setting, Choice) -> Unit = { setting, choice -> model.act { camera.set(setting, choice) } }
    Column(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            GridCells.Adaptive(168.dp), Modifier.weight(1f), contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Title("Control")
                        Words(
                            (if (state.video) "Video" else "Photo") + "  ·  " + if (state.phoneHasDials) "The phone sets the exposure" else "The dials set the exposure",
                            size = 14, color = Tint.dim,
                        )
                    }
                    if (state.recipes.isNotEmpty()) WordButton("Recipes") { model.screen.value = Screen.Recipes }
                }
            }
            items(Setting.entries.filter { it in state.settings }) { setting ->
                val value = state.settings.getValue(setting)
                Tile(setting, value, setting == open, Modifier.choose(setting, value, { open = if (open == setting) null else setting }) { set(setting, it) })
            }
        }
        DialPanel(model, camera, state, open, Modifier.fillMaxWidth().padding(12.dp))
    }
}

@Composable
private fun Tile(setting: Setting, state: SettingState, open: Boolean, modifier: Modifier) = Row(
    modifier.clip(RoundedCornerShape(18.dp)).background(if (open) Tint.line else Tint.panel).height(68.dp).padding(start = 16.dp, end = 10.dp),
    Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Words(setting.title, size = 13, color = Tint.dim, lines = 1)
        val color = if (open) Tint.accent else if (state.writable) Tint.ink else Tint.dim
        Words(state.current.label, size = 18, weight = FontWeight.SemiBold, lines = 1, color = color, shrink = true)
    }
    if (state.writable) Glyph(Icons.upDown, null, size = 18.dp, color = Tint.dim)
}

/** The dial of the setting that is open. */
@Composable
fun DialPanel(model: Model, camera: Camera, state: CameraState, open: Setting?, modifier: Modifier) {
    val value = state.settings[open] ?: return
    if (open == Setting.PictureControl) Tuning(model, camera, state, value, modifier)
    else Dial(value, modifier.glass(18.dp, back = Tint.darkGlass)) { model.act { camera.set(open!!, it) } }
}

/** The Picture Control in use, its values, and the dial of one of them. */
@Composable
private fun Tuning(model: Model, camera: Camera, state: CameraState, control: SettingState, modifier: Modifier) = Column(modifier, Arrangement.spacedBy(6.dp)) {
    var open by remember { mutableStateOf<String?>(null) }
    state.tuning[open]?.let { value ->
        key(open) { Dial(value, Modifier.fillMaxWidth().glass(18.dp, back = Tint.darkGlass)) { model.act { camera.tune(open!!, it) } } }
    }
    Row(Modifier.fillMaxWidth().fadeEdges(10.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp)) {
        ValueBox(control.current.label, "Choose", false, Modifier.menu(control.writable) {
            control.choices.map { MenuItem(it.label, it == control.current) { model.act { camera.set(Setting.PictureControl, it) } } }
        })
        if (state.tuned) ValueBox("Reset", "All", false, Modifier.tap { model.act { camera.tune("", null) } })
        for ((name, value) in state.tuning) ValueBox(value.current.label, name, name == open, Modifier.tap { open = if (open == name) null else name })
    }
}

/** A value on the glass over the picture. */
@Composable
fun ValueBox(value: String, name: String, open: Boolean, modifier: Modifier, enabled: Boolean = true) = Column(
    modifier.glass(12.dp, if (open) Tint.accent else Tint.edge, Tint.darkGlass).height(48.dp).widthIn(min = 48.dp).padding(horizontal = 7.dp),
    Arrangement.Center, Alignment.CenterHorizontally,
) {
    Words(value, size = 16, weight = FontWeight.SemiBold, lines = 1, color = if (open) Tint.accent else if (enabled) Tint.ink else Tint.dimOnGlass.copy(alpha = 0.5f))
    Words(name, size = 10, color = Tint.dimOnGlass, lines = 1)
}
