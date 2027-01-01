package sightline.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import sightline.Model
import sightline.Note
import sightline.OnBack
import sightline.RECIPES_HOME
import sightline.camera.Camera
import sightline.camera.CameraState
import sightline.camera.Choice
import sightline.camera.Curve
import sightline.camera.Recipe
import sightline.camera.Setting
import sightline.camera.Taste
import sightline.label
import sightline.picture.Look
import sightline.picture.Monitor
import sightline.picture.bitmapOf
import sightline.picture.draw
import sightline.picture.lut
import sightline.recipeFiles
import sightline.recipeMaker
import sightline.resources.Res
import sightline.tr

private val STOCK = listOf("Ibis", "Spoonbill", "Heron", "Sunset", "Egret")

private enum class Shelf(val title: String) { Collection("Collection"), Phone("My recipes"), Slots("Camera") }

/** A photo to show the recipes on, and the look that it has already. */
private class Subject(val photo: ImageBitmap, val look: Taste?) {
    fun with(recipe: Recipe, width: Int) = recipe.taste.draw(photo, minOf(photo.width, width), look)
}

/** What the user looks at: a recipe, and the words of the one who made it. */
private class Chosen(val recipe: Recipe, val words: String?, val own: Boolean)

/**
 * Recipes for the colors: a collection for everybody, the ones of the user, and the slots of the camera. The app simulates how a
 * recipe looks, on the live picture or on a photo. In a slot of the camera, the live picture shows it exactly.
 */
@Composable
fun RecipeScreen(model: Model, camera: Camera?, wide: Boolean) {
    var shelf by rememberSaveable { mutableStateOf(Shelf.Collection) }
    var chosen by remember { mutableStateOf<Chosen?>(null) }
    var changes by remember { mutableStateOf<Map<String, Choice>?>(null) } // while the user adjusts the chosen one
    val draft = remember(chosen, changes) { chosen?.let { changes?.let { new -> recipeFiles.tune(it.recipe, new) } } }
    var saves by remember { mutableStateOf(false) }
    var doomed by remember { mutableStateOf<Recipe?>(null) } // on the phone
    var emptied by remember(camera) { mutableStateOf<Int?>(null) } // a slot of the camera
    val live = camera?.let { rememberLive(it, null, Curve.Rec709) }
    val stock by produceState(emptyList<Subject>()) {
        value = withContext(Dispatchers.Default) { STOCK.map { Subject(Res.readBytes("files/stock/${it.lowercase()}.jpg").decodeToImageBitmap(), null) } }
    }
    val state = camera?.state?.collectAsState()?.value
    val usable = state != null && state.curve == Curve.Rec709 && state.look?.canGoBack != false
    var picked by rememberSaveable { mutableStateOf<Int?>(null) } // one of the stock photos, or null for the live picture
    var seen by remember(camera) { mutableStateOf<Subject?>(null) } // the live picture of a moment ago
    val look = { live?.value?.let { seen = Subject(it.picture, state?.look) } }
    val there = usable && live?.value != null
    LaunchedEffect(there) { if (there && seen == null) look() }
    val onLive = picked == null && usable
    val subject = if (onLive) seen else stock.getOrNull(picked ?: 0)
    LaunchedEffect(Unit) { model.act { model.readRecipes() } }
    DisposableEffect(Unit) { onDispose { model.trial.value = null } }

    val stage = @Composable { modifier: Modifier ->
        Column(modifier, Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            if (draft == null) Stage(model, camera, live, subject, onLive, chosen, { chosen = null }, { recipe ->
                if (chosen?.recipe != recipe) chosen = Chosen(recipe, null, false)
                changes = emptyMap()
            }, { emptied = it }) { doomed = it }
            else {
                Preview(camera, live, subject, onLive, draft) { changes = null }
                Facts(draft.name, null, null)
                Buttons {
                    Push(tr("Reset"), enabled = draft != chosen?.recipe) { changes = emptyMap() }
                    Push(tr("Save"), weight = Weight.Main, enabled = draft != chosen?.recipe) { saves = true }
                }
            }
        }
    }
    val photos = @Composable {
        Photos(stock, seen, if (onLive) null else picked ?: 0, camera != null) { new ->
            if (new == null && !usable) model.note.value = Note(tr("The live picture shows N-Log, HLG or black and white now, so it cannot show other colors"))
            else picked = new
            if (new == null && usable) look()
        }
    }
    val shelves = @Composable { modifier: Modifier ->
        val now = changes
        val start = chosen?.recipe
        if (now != null && start != null) Knobs(start, now, photos, modifier) { name, choice -> changes = now + (name to choice) }
        else Column(modifier) {
            Segments(if (camera?.recipes == null) Shelf.entries - Shelf.Slots else Shelf.entries, shelf, { tr(it.title) }, Modifier.fillMaxWidth().padding(vertical = 8.dp)) { shelf = it }
            Cards(model, camera, shelf, subject, chosen?.recipe, { chosen = it }, photos)
        }
    }
    if (wide) Row(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(14.dp)) {
        stage(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()))
        shelves(Modifier.width(360.dp).fillMaxHeight())
    } else Column {
        stage(Modifier.fillMaxWidth().padding(top = 6.dp))
        shelves(Modifier.weight(1f).padding(horizontal = 12.dp))
    }
    if (draft != null) OnBack { changes = null }
    if (draft != null && saves) {
        Name(model, draft, { saves = false }) { new, old ->
            model.save(new, old)
            shelf = Shelf.Phone
            chosen = Chosen(new, null, true)
            changes = null
            saves = false
        }
    }
    doomed?.let { recipe ->
        Ask(tr("Delete %1?", recipe.name), tr("It goes away from the phone. The camera keeps its own."), { doomed = null }) { width ->
            Push(tr("Delete"), width, Weight.Danger) {
                model.forget(recipe)
                chosen = null
                doomed = null
            }
        }
    }
    emptied?.let { slot ->
        val recipe = state?.recipes?.getOrNull(slot) ?: return@let
        val own by model.recipes.collectAsState()
        val about = if (recipe in own) tr("It goes away from the camera. The phone keeps its own.") else tr("It goes away from the camera, and the phone has no copy.")
        Ask(tr("Delete %1?", "${camera.slotName(slot)}  ${recipe.name}"), about, { emptied = null }) { width ->
            Push(tr("Delete"), width, Weight.Danger) {
                model.act { camera.recipes?.remove(slot) }
                emptied = null
            }
        }
    }
}

/** The big picture with the name and the buttons of what it shows. */
@Composable
private fun ColumnScope.Stage(
    model: Model, camera: Camera?, live: State<Live?>?, subject: Subject?, onLive: Boolean, chosen: Chosen?, onClose: () -> Unit,
    onAdjust: (Recipe) -> Unit, onEmpty: (Int) -> Unit, onDelete: (Recipe) -> Unit,
) {
    val trial by model.trial.collectAsState()
    val now = trial
    if (chosen != null && now == null) {
        Preview(camera, live, subject, onLive, chosen.recipe, onClose)
        Facts(chosen.recipe.name, chosen.words?.let { tr(it) }, label(chosen.recipe.about, recipeMaker))
        Buttons {
            if (camera?.recipes != null) {
                val state by camera.state.collectAsState()
                TryIt(state, camera::slotName) { slot -> model.tryOut(chosen.recipe, slot, camera) }
            }
            RoundButton(Icons.control, tr("Adjust")) { onAdjust(chosen.recipe) }
            RoundButton(Icons.share, tr("Share")) { model.share(chosen.recipe) }
            if (chosen.own) RoundButton(Icons.trash, tr("Delete"), color = Tint.record) { onDelete(chosen.recipe) }
        }
    } else if (camera != null && live != null) {
        val state by camera.state.collectAsState()
        val prefs by model.prefs.collectAsState()
        Picture(model, camera, live, prefs.copy(tools = emptySet()), null, state, Modifier)
        if (now != null) {
            Facts(now.new.name, tr("The live picture shows it from slot %1", camera.slotName(now.slot)), null)
            Buttons {
                Push(if (now.old == null) tr("Use the one before") else tr("Put the old one back")) { model.undo(now, camera) }
                Push(tr("Keep it"), weight = Weight.Main) {
                    model.trial.value = null
                    onClose()
                }
            }
        } else {
            val used = state.recipeInUse?.let { state.recipes.getOrNull(it) }
            val own by model.recipes.collectAsState()
            Facts(label(state.label(Setting.Look).orEmpty()), tr("In use on the camera"), used?.about?.let(::label))
            if (used != null) Buttons {
                if (used !in own) Push(tr("Copy to my recipes")) { model.act { model.keep(used) } }
                RoundButton(Icons.control, tr("Adjust")) { onAdjust(used) }
                RoundButton(Icons.share, tr("Share")) { model.share(used) }
                RoundButton(Icons.trash, tr("Delete"), color = Tint.record) { onEmpty(state.recipeInUse!!) }
            }
        }
    } else {
        subject?.photo?.let { Image(it, tr("A sample photo"), Modifier.aspectRatio(it.width / it.height.toFloat())) }
        Facts(tr("Recipes"), tr("Choose one to see about what it does. With a camera, the live picture shows it."), null)
    }
}

/** About how the recipe looks, on the live picture or on a photo. */
@Composable
private fun Preview(camera: Camera?, live: State<Live?>?, subject: Subject?, onLive: Boolean, recipe: Recipe, onClose: () -> Unit) =
    Box(Modifier.aspectRatio(subject?.photo?.run { width / height.toFloat() } ?: 1.5f)) {
        val now = live?.value?.takeIf { onLive }?.let { Subject(it.picture, camera?.state?.collectAsState()?.value?.look) } ?: subject
        if (now != null) Compared(now, recipe)
        OnPicture { RoundButton(Icons.close, tr("Close the preview"), Modifier.align(Alignment.TopEnd).padding(8.dp), onClick = onClose) }
    }

/** The values of a recipe, and the dial of one of them. The preview follows the dial. */
@Composable
private fun Knobs(start: Recipe, changes: Map<String, Choice>, photos: @Composable () -> Unit, modifier: Modifier, onTurn: (String, Choice) -> Unit) =
    Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
        val values = remember(start, changes) { recipeFiles.tuning(start).mapValues { (name, value) -> value.copy(current = changes[name] ?: value.current) } }
        var open by remember(start) { mutableStateOf(values.keys.first()) }
        photos()
        key(open) {
            val name = open
            Dial(values.getValue(name), Modifier.fillMaxWidth().glass(18.dp, back = Tint.darkGlass), onTurn = { onTurn(name, it) }) { onTurn(name, it) }
        }
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(6.dp)) {
            for ((name, value) in values) ValueBox(label(value.current.label), tr(name), name == open, Modifier.tap { open = name })
        }
        Words(tr("The preview cannot show sharpening, mid-range and clarity. The camera does."), Modifier.padding(horizontal = 8.dp), size = 13, color = Tint.dim)
    }

/** Asks for the name of what the user made. One with the same name makes room for it. */
@Composable
private fun Name(model: Model, recipe: Recipe, onClose: () -> Unit, onSave: (new: Recipe, old: Recipe?) -> Unit) {
    val own by model.recipes.collectAsState()
    val name = rememberTextFieldState(remember { nextName(recipe, (own + model.collection.value.map { it.recipe }).map { it.name }) })
    val new = recipeFiles.rename(recipe, name.text.toString())
    val old = own.find { it.name == new?.name }
    Ask(tr("Save your recipe"), tr("It goes to My recipes. From there you can try it on the camera or share it."), onClose, tr("Go on adjusting")) { width ->
        BasicTextField(
            name, width.semantics { contentDescription = tr("Name") }, lineLimits = TextFieldLineLimits.SingleLine,
            inputTransformation = { if (length > 0 && recipeFiles.rename(recipe, toString()) == null) revertAllChanges() },
            textStyle = TextStyle(color = Tint.ink, fontSize = 16.sp), cursorBrush = SolidColor(Tint.accent),
            decorator = { field -> Box(Modifier.border(1.dp, Tint.faint, RoundedCornerShape(14.dp)).heightIn(min = 46.dp).padding(horizontal = 16.dp), Alignment.CenterStart) { field() } },
        )
        Push(if (old == null) tr("Save") else tr("Replace %1", old.name), width, Weight.Main, enabled = new != null) { onSave(new!!, old) }
    }
}

/** "Velvet 2" after "Velvet", as short as a camera wants it. */
private fun nextName(recipe: Recipe, taken: List<String>): String {
    val plain = recipe.name.replace(Regex(" \\d+$"), "")
    return generateSequence(2) { it + 1 }.map { number ->
        (plain.length downTo 0).firstNotNullOf { length -> "${plain.take(length)} $number".takeIf { recipeFiles.rename(recipe, it) != null } }
    }.first { it !in taken }
}

/** What the recipes show their colors on: the live picture, or a photo that came with the app. */
@Composable
private fun Photos(stock: List<Subject>, live: Subject?, now: Int?, camera: Boolean, onPick: (Int?) -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp), Arrangement.spacedBy(8.dp),
) {
    val shape = RoundedCornerShape(10.dp)
    @Composable
    fun Pick(photo: ImageBitmap?, name: String, on: Boolean, new: Int?) = Box(
        Modifier.tap { onPick(new) }.size(66.dp, 44.dp).clip(shape).background(Tint.panel).then(if (on) Modifier.border(2.dp, Tint.accent, shape) else Modifier)
            .semantics { contentDescription = name },
        Alignment.Center,
    ) {
        photo?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (new == null) Words(tr("Live"), Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 1.dp), size = 12, color = Color.White, weight = FontWeight.SemiBold)
    }
    if (camera) Pick(live?.photo, tr("Show the recipes on the live picture"), now == null, null)
    stock.forEachIndexed { at, one -> Pick(one.photo, tr("Show the recipes on the photo %1", STOCK[at]), now == at, at) }
}

/** The photo on the left, and about what the recipe makes of it on the right. A finger moves the line between them. */
@Composable
private fun Compared(subject: Subject, recipe: Recipe) {
    val monitor = remember { Monitor() }
    val lut by produceState<ImageBitmap?>(null, subject.look, recipe) {
        value = withContext(Dispatchers.Default) { recipe.taste.lut(subject.look).let { bitmapOf(it.strip(), it.size * it.size, it.size) } }
    }
    var line by rememberSaveable { mutableStateOf(0.5f) }
    Canvas(
        Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = tr("Original on the left, %1 simulated on the right. Drag to compare", recipe.name) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    var finger = awaitFirstDown()
                    while (finger.pressed) {
                        line = (finger.position.x / size.width).coerceIn(0f, 1f)
                        finger.consume()
                        finger = awaitPointerEvent().changes.first()
                    }
                }
            },
    ) {
        val whole = IntSize(size.width.roundToInt(), size.height.roundToInt())
        val x = line * size.width
        drawImage(subject.photo, dstSize = whole)
        val photo = subject.photo
        lut?.let {
            clipRect(left = x) {
                scale(size.width / photo.width, size.height / photo.height, Offset.Zero) {
                    drawRect(ShaderBrush(monitor.shader(photo, Look(it))), size = Size(photo.width.toFloat(), photo.height.toFloat()))
                }
            }
        }
        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
        drawCircle(Color.White, 9.dp.toPx(), Offset(x, size.height / 2))
    }
    Row(Modifier.fillMaxSize().padding(8.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
        for ((side, seen) in listOf("Original" to (line > 0.25f), "Simulated" to (line < 0.75f))) {
            Words(tr(side), Modifier.alpha(if (seen) 1f else 0f).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 4.dp), size = 12, color = Color.White)
        }
    }
}

@Composable
private fun Facts(name: String, words: String?, about: String?) = Column(Modifier.padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Words(name, size = 19, weight = FontWeight.Bold, lines = 1)
    if (words != null) Words(words, size = 14, align = TextAlign.Center)
    if (about != null) Words(about, Modifier.padding(top = 2.dp), size = 12, color = Tint.dim, align = TextAlign.Center)
}

@Composable
private fun Buttons(content: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { content() }

@Composable
private fun TryIt(state: CameraState, slotName: (Int) -> String, onPick: (Int) -> Unit) = Box(
    Modifier.menu {
        state.recipes.mapIndexed { slot, old -> MenuItem("${slotName(slot)}  " + (old?.let { tr("replaces %1", it.name) } ?: tr("is empty")), false) { onPick(slot) } }
    }.clip(CircleShape).background(Tint.fill).heightIn(min = 46.dp).padding(horizontal = 20.dp),
    Alignment.Center,
) { Words(tr("Try on the camera"), color = Color.Black, weight = FontWeight.SemiBold, lines = 1) }

private fun Camera.slotName(slot: Int) = recipes?.slotName(slot).orEmpty()

@Composable
private fun Cards(model: Model, camera: Camera?, shelf: Shelf, subject: Subject?, chosen: Recipe?, onChoose: (Chosen?) -> Unit, photos: @Composable () -> Unit) {
    val collection by model.collection.collectAsState()
    val own by model.recipes.collectAsState()
    val picker = rememberFilePickerLauncher(mode = FileKitMode.Multiple()) { files -> if (!files.isNullOrEmpty()) model.addRecipes(files, camera) }
    val web = LocalUriHandler.current
    val slots = camera?.state?.collectAsState()?.value
    LazyVerticalGrid(
        GridCells.Fixed(2), Modifier.semantics { contentDescription = tr("The recipes") }, contentPadding = PaddingValues(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        whole(photos)
        when (shelf) {
            Shelf.Collection -> {
                for ((group, some) in collection.groupBy { it.group }) {
                    whole { Words(tr(group), Modifier.padding(top = 4.dp), size = 17, weight = FontWeight.Bold) }
                    items(some) { one ->
                        Card(one.recipe, subject, one.recipe == chosen, one.recipe.name) { onChoose(Chosen(one.recipe, if (one.by == "Sightline") tr(one.about) else tr(one.about) + "  ·  " + tr("by %1", one.by), false)) }
                    }
                }
                whole {
                    Group(about = tr("The cards show about how a recipe looks. The collection is on GitHub, and everybody can add to it.")) {
                        Line(tr("Look for new recipes"), Modifier.tap { model.renewCollection() }, color = Tint.accent)
                        Line(tr("Add a recipe on GitHub"), Modifier.tap { web.openUri(RECIPES_HOME) }, color = Tint.accent)
                    }
                }
            }
            Shelf.Phone -> {
                items(own) { recipe -> Card(recipe, subject, recipe == chosen, recipe.name) { onChoose(Chosen(recipe, null, true)) } }
                whole {
                    Group(about = tr("Open %1 files here. Your recipes also keep each one that a new one replaces on the camera.", tr(recipeFiles.endings.map { ".$it" }))) {
                        Line(tr("Open files"), Modifier.tap { picker.launch() }, color = Tint.accent)
                        Line(tr("Find more on %1", recipeFiles.source), Modifier.tap { web.openUri("https://${recipeFiles.source}") }, color = Tint.accent)
                    }
                }
            }
            Shelf.Slots -> slots?.recipes?.forEachIndexed { slot, recipe ->
                item {
                    if (recipe == null) Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(14.dp)).background(Tint.panel))
                        Words("${camera.slotName(slot)}  " + tr("Empty"), Modifier.padding(horizontal = 4.dp), size = 14, color = Tint.dim)
                    }
                    else Card(recipe, subject, slot == slots.recipeInUse, "${camera.slotName(slot)}  ${recipe.name}") {
                        onChoose(null)
                        model.trial.value = null
                        model.act { camera.recipes?.use(slot) }
                    }
                }
            }
        }
    }
}

private fun LazyGridScope.whole(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }

/** The photo with the recipe, and the name. */
@Composable
private fun Card(recipe: Recipe, subject: Subject?, on: Boolean, name: String, onClick: () -> Unit) = Column(Modifier.tap(onClick = onClick), Arrangement.spacedBy(5.dp)) {
    val picture by produceState<ImageBitmap?>(null, subject, recipe) { value = subject?.let { withContext(Dispatchers.Default) { it.with(recipe, 360) } } }
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.aspectRatio(1.5f).clip(shape).background(Tint.panel).then(if (on) Modifier.border(2.dp, Tint.accent, shape) else Modifier)) {
        picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
    Words(name, Modifier.padding(horizontal = 4.dp), size = 14, color = if (on) Tint.accent else Tint.ink, weight = FontWeight.Medium, lines = 1)
}
