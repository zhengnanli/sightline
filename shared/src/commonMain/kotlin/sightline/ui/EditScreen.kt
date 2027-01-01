package sightline.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sightline.Model
import sightline.Note
import sightline.OnBack
import sightline.PhoneAlbum
import sightline.camera.CameraFile
import sightline.camera.Detail
import sightline.camera.Choice
import sightline.camera.SettingState
import sightline.picture.Adjust
import sightline.picture.Darkroom
import sightline.picture.Edit
import sightline.picture.jpegOf
import sightline.picture.withFacts
import sightline.tr

private val shapes = listOf("Original" to null, "1:1" to 1f, "4:5" to 0.8f, "5:4" to 1.25f, "2:3" to 2 / 3f, "3:2" to 1.5f, "16:9" to 16 / 9f, "9:16" to 9 / 16f)
private val scales = Adjust.entries.associateWith { what -> (-what.steps..what.steps).map { Choice(it, label(what, it)) } }

/** -0.3, 0 or +15. */
private fun label(what: Adjust, steps: Int): String {
    val tenths = (steps * what.step * 10).roundToInt()
    val number = "${abs(tenths) / 10}" + if (what.step < 1) ".${abs(tenths) % 10}" else ""
    return (if (steps > 0) "+" else if (steps < 0) "−" else "") + if (steps == 0) "0" else number
}

/** A quick edit of a photo on the phone. The photo stays as it is, and the app saves a copy. */
/** The end of the name of an edited copy. */
const val EDITED = " edited.jpg"

@Composable
fun EditScreen(model: Model, phone: PhoneAlbum, file: CameraFile, onClose: () -> Unit) {
    var saving by remember { mutableStateOf(false) }
    val close = { if (!saving) onClose() }
    OnBack(run = close)
    var edit by remember { mutableStateOf(Edit()) }
    var open by remember { mutableStateOf(Adjust.Exposure) }
    val photo by produceState<ImageBitmap?>(null, file) { value = runCatching { phone.preview(file, Detail.Screen) }.getOrNull() }
    val layer = rememberGraphicsLayer()

    Box(Modifier.fillMaxSize().background(Tint.back).clickable(null, null) { }) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { photo?.let { Photo(it, edit) { new -> edit = new } } }
            Row(Modifier.fadeEdges().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), Arrangement.spacedBy(6.dp)) {
                for (what in Adjust.entries) ValueBox(tr(what.title), label(what, edit.steps[what] ?: 0), what == open, Modifier.tap { open = what })
                ValueBox(tr("Crop"), tr(shapes.first { it.second == edit.ratio }.first), false, Modifier.menu {
                    shapes.map { (name, ratio) -> MenuItem(name, ratio == edit.ratio) { edit = edit.copy(ratio = ratio) } }
                })
                ValueBox(tr("Turn"), "${edit.turns * 90}°", false, Modifier.tap { edit = edit.copy(turns = (edit.turns + 1) % 4) })
            }
            val steps = scales.getValue(open)
            val turn = { choice: Choice -> edit = edit.copy(steps = edit.steps + (open to choice.id as Int)) }
            Dial(
                SettingState(steps[(edit.steps[open] ?: 0) + open.steps], steps, true),
                Modifier.widthIn(max = 640.dp).fillMaxWidth().glass(18.dp, back = Tint.darkGlass), onTurn = turn, onPick = turn,
            )
        }
        RoundButton(Icons.close, tr("Cancel"), Modifier.align(Alignment.TopStart).padding(12.dp), onClick = close)
        Push(if (saving) tr("Saving") else tr("Save a copy"), Modifier.align(Alignment.TopEnd).padding(12.dp), Weight.Main, enabled = !saving && edit != Edit()) {
            saving = true
            model.act {
                try {
                    val name = file.name.substringBeforeLast('.') + EDITED
                    val new = develop(layer, phone.preview(file, Detail.Full)!!, edit)
                    withContext(Dispatchers.Default) { phone.add(name, withFacts(jpegOf(new), phone.bytes(file))) }
                    model.note.value = Note(tr("The copy is in your photos"))
                    onClose()
                } finally {
                    saving = false
                }
            }
        }
    }
}

/** The graphics chip makes the whole new photo at once. */
private suspend fun develop(layer: GraphicsLayer, photo: ImageBitmap, edit: Edit): ImageBitmap {
    val cut = edit.cut(photo.width, photo.height)
    val size = IntSize(cut.width.roundToInt(), cut.height.roundToInt())
    layer.record(Density(1f), LayoutDirection.Ltr, size) { drawRect(ShaderBrush(Darkroom().shader(photo, edit, cut))) }
    return layer.toImageBitmap()
}

/** One finger moves the photo behind the frame, and two make it larger. */
@Composable
private fun Photo(photo: ImageBitmap, edit: Edit, onEdit: (Edit) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
    val darkroom = remember { Darkroom() }
    val now by rememberUpdatedState(edit)
    val change by rememberUpdatedState(onEdit)
    val cut = edit.cut(photo.width, photo.height)
    val shape = cut.width / cut.height
    Canvas(
        Modifier.aspectRatio(shape, matchHeightConstraintsFirst = maxWidth / maxHeight > shape).semantics { contentDescription = tr("The photo") }.pointerInput(photo) {
            detectTransformGestures { _, pan, grow, _ -> change(now.moved(pan * (now.cut(photo.width, photo.height).width / size.width), grow, photo.width, photo.height)) }
        },
    ) {
        scale(size.width / cut.width, size.height / cut.height, Offset.Zero) {
            drawRect(ShaderBrush(darkroom.shader(photo, edit, cut)), size = Size(cut.width, cut.height))
        }
    }
}

@Composable
private fun ValueBox(name: String, value: String, open: Boolean, modifier: Modifier) = Column(
    modifier.glass(14.dp, edge = if (open) Tint.accent else Tint.edge).padding(horizontal = 14.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Words(value, size = 16, weight = FontWeight.SemiBold, color = if (open) Tint.accent else Tint.ink, lines = 1)
    Words(name, size = 11, color = Tint.dimOnGlass, lines = 1)
}
