package sightline.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import sightline.Appearance
import sightline.KeepScreenOn
import sightline.Link
import sightline.Model
import sightline.Note
import sightline.Screen
import sightline.SystemParts
import sightline.camera.Camera
import sightline.camera.CameraFile
import sightline.maker
import sightline.speak
import sightline.tr

private val Screen.icon: ImageVector get() = when (this) {
    Screen.Connect -> Icons.connect
    Screen.View -> Icons.view
    Screen.Control -> Icons.control
    Screen.Recipes -> Icons.recipes
    Screen.Gallery -> Icons.gallery
    Screen.Settings -> Icons.settings
}

@Composable
fun App(model: Model) {
    val prefs by model.prefs.collectAsState()
    val screen by model.screen.collectAsState()
    val link by model.link.collectAsState()
    val camera = (link as? Link.On)?.camera
    val photos = remember(camera) { mutableStateOf<Photos?>(null) }
    val edited = remember { mutableStateOf<CameraFile?>(null) }
    val night = prefs.appearance == Appearance.Night
    val dark = if (prefs.appearance == Appearance.System) null else prefs.appearance != Appearance.Light
    val system = LocaleList.current
    LaunchedEffect(prefs.language, system) { speak(prefs.language) }
    LaunchedEffect(camera) { maker = camera?.brand }
    SystemParts(if (photos.value != null || edited.value != null) true else dark, night)
    CompositionLocalProvider(
        LocalMenu provides remember { mutableStateOf(null) },
        LocalTint provides if (night) nightTints else if (dark ?: isSystemInDarkTheme()) darkTints else lightTints,
    ) { Box(if (night) Modifier.onlyRed() else Modifier) { Screens(model, screen, link, camera, photos, edited) } }
}

@Composable
private fun Screens(model: Model, screen: Screen, link: Link, camera: Camera?, openPhotos: MutableState<Photos?>, openEditor: MutableState<CameraFile?>) {
    var photos by openPhotos
    var edited by openEditor
    if (camera != null) {
        val resting by model.resting.collectAsState()
        if (!resting) KeepScreenOn()
    }
    LifecycleStartEffect(model) {
        model.window(comes = true)
        onStopOrDispose { model.window(comes = false) }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Tint.back).pointerInput(model) { countTouches(model) }.windowInsetsPadding(WindowInsets.safeDrawing)) {
        val wide = maxWidth > maxHeight
        val content = @Composable { modifier: Modifier ->
            Box(modifier) {
                when (screen) {
                    Screen.Connect -> ConnectScreen(model, link)
                    Screen.View -> if (camera == null) NoCamera(model, link) else ViewScreen(model, camera, wide)
                    Screen.Control -> if (camera == null) NoCamera(model, link) else ControlScreen(model, camera)
                    Screen.Recipes -> RecipeScreen(model, camera, wide)
                    Screen.Gallery -> if (camera == null && model.phone == null) NoCamera(model, link) else GalleryScreen(model, camera, wide) { photos = it }
                    Screen.Settings -> SettingsScreen(model)
                }
            }
        }
        if (wide) Row {
            Column(Modifier.width(68.dp).fillMaxHeight().padding(vertical = 10.dp, horizontal = 4.dp).clip(RoundedCornerShape(30.dp)).background(Tint.panel).padding(4.dp)) {
                for (item in Screen.entries) Tab(item, item == screen, Modifier.fillMaxWidth().weight(1f)) { model.screen.value = item }
            }
            content(Modifier.weight(1f).fillMaxHeight())
        } else Column {
            content(Modifier.weight(1f).fillMaxWidth())
            Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 8.dp).fillMaxWidth().height(62.dp).clip(CircleShape).background(Tint.panel).padding(4.dp)) {
                for (item in Screen.entries) Tab(item, item == screen, Modifier.weight(1f).fillMaxHeight()) { model.screen.value = item }
            }
        }
        OnPicture {
            photos?.let { PhotoScreen(model, it, onEdit = { file -> edited = file }) { photos = null } }
            edited?.let { file -> EditScreen(model, model.phone!!, file) { edited = null } }
        }
        Banner(model, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
    }
    MenuLayer(clear = screen == Screen.View) // it covers the whole window
}

private suspend fun PointerInputScope.countTouches(model: Model) = awaitPointerEventScope {
    while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) model.touches.value++
}

@Composable
private fun Tab(screen: Screen, here: Boolean, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.background(if (here) Tint.line else Color.Transparent, RoundedCornerShape(26.dp)) // no clip, because the corners would cut a long word
        .clickable(null, null, role = Role.Tab, onClick = onClick).semantics { selected = here },
    Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    val color = if (here) Tint.accent else Tint.ink
    Glyph(screen.icon, null, color = color)
    Words(tr(screen.title), Modifier.padding(horizontal = 2.dp), size = 10, color = color, weight = FontWeight.Medium, lines = 1, shrink = true)
}

@Composable
private fun NoCamera(model: Model, link: Link) = Column(
    Modifier.fillMaxSize(), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Glyph(Icons.view, null, size = 52.dp, color = Tint.dim)
    Words(if (link is Link.Working) link.what else tr("No Camera"), size = 22, weight = FontWeight.Bold)
    Push(tr("Connect a camera"), Modifier.padding(top = 10.dp), Weight.Main) { model.screen.value = Screen.Connect }
}

/** What the user should know, from above like a notification. It goes away by itself. */
@Composable
private fun Banner(model: Model, modifier: Modifier) {
    val note by model.note.collectAsState()
    LaunchedEffect(note) {
        delay(if (note?.again == null) 5.seconds else 9.seconds)
        model.note.value = null
    }
    val last = remember { arrayOfNulls<Note>(1) }.also { if (note != null) it[0] = note }[0]
    AnimatedVisibility(note != null, modifier, fadeIn() + slideInVertically { -it }, fadeOut() + slideOutVertically { -it }) {
        Row(
            Modifier.padding(horizontal = 12.dp).widthIn(max = 560.dp).clip(RoundedCornerShape(26.dp)).background(Tint.bar)
                .clickable(null, null) { model.note.value = null }.padding(start = 20.dp, end = if (last?.again == null) 20.dp else 8.dp, top = 8.dp, bottom = 8.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            Words(last?.text.orEmpty(), Modifier.weight(1f, fill = false).padding(vertical = 6.dp), size = 15, weight = FontWeight.Medium)
            last?.again?.let { again ->
                Push(tr("Let the phone set it"), weight = Weight.Main) {
                    model.note.value = null
                    model.act {
                        (model.link.value as? Link.On)?.camera?.takeDials(true)
                        again()
                    }
                }
            }
        }
    }
}
