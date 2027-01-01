package sightline

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.createDirectories
import io.github.vinceglb.filekit.delete
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.exists
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.list
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.readBytes
import io.github.vinceglb.filekit.readString
import io.github.vinceglb.filekit.sink
import io.github.vinceglb.filekit.write
import io.github.vinceglb.filekit.writeString
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import sightline.camera.Camera
import sightline.camera.CameraFile
import sightline.camera.CameraMessage
import sightline.camera.Choice
import sightline.camera.LiveQuality
import sightline.camera.MustPair
import sightline.camera.OnTheDial
import sightline.camera.Recipe
import sightline.camera.Setting
import sightline.camera.connect
import sightline.picture.Lut
import sightline.picture.Scope
import sightline.ptp.LinkLost
import sightline.ptp.PtpIp
import sightline.ptp.Refused
import sightline.resources.Res

enum class Screen(val title: String) { Connect("Connect"), View("View"), Control("Control"), Recipes("Recipes"), Gallery("Gallery"), Settings("Settings") }

/** What the user can lay over the live picture. */
enum class Tool(val title: String) {
    Lut("LUT"), FalseColor("False color"), Zebra("Zebra"), Peaking("Peaking"), Scope("Scope"),
    Grid("Grid"), FrameLines("Frame"), Level("Level"), Sound("Sound"), Info("Info"),
}

@Serializable
data class SavedCamera(val host: String, val name: String)

/** Where a small window is, as a part of the free room: 0 is left or above, 1 is right or below. So it fits a screen of any size. */
@Serializable
data class Place(val x: Float, val y: Float)

/** Where the code of the app is, and where the recipes are. */
const val HOME = "https://github.com/zhengnanli/sightline"
const val RECIPES_HOME = "$HOME-recipes"

/** The photos and the editor are dark with [Light], too. [Night] is for eyes that are used to the dark: all is dark red, and the pictures are as well. */
enum class Appearance(val title: String) { System("System"), Light("Light"), Dark("Dark"), Night("Night, all in red") }

/** What the app remembers. */
@Serializable
data class Prefs(
    /** 16 bytes that a camera remembers when it pairs. A new one would mean to pair again. */
    val identity: List<Int> = List(16) { Random.nextInt(256) },
    val cameras: List<SavedCamera> = emptyList(),
    val tools: Set<Tool> = setOf(Tool.Lut, Tool.Scope, Tool.Level, Tool.Sound, Tool.Info),
    /** The name of a file in the folder of the LUTs, or null for the one of the app. */
    val lut: String? = null,
    val scope: Scope = Scope.Waveform,
    val zebra: Int = 95,
    val meter: Boolean = true,
    /** How many seconds the shutter button waits. */
    val timer: Int = 0,
    val peaking: Int = 2,
    val frameLines: Float = 2.39f,
    val squeeze: Float = 1f,
    val quality: LiveQuality = LiveQuality.Normal,
    /** Minutes without a touch until the live picture rests, or 0 for never. */
    val restAfter: Int = 2,
    val getMarked: Boolean = false,
    val appearance: Appearance = Appearance.System,
    /** One of [languages], or null for the one of the system. */
    val language: String? = null,
    /** How large the pictures in the gallery are, from -2 to 2. */
    val tiles: Int = 0,
    /** The small windows that the user moved. */
    val places: Map<String, Place> = emptyMap(),
    /** Files that are on the phone already. */
    val saved: Set<String> = emptySet(),
)

sealed interface Link {
    data object Off : Link
    data class Working(val what: String) : Link
    data class Pairing(val host: String, val question: MustPair) : Link
    data class On(val camera: Camera, val host: String) : Link
}

/** A line for the user. [again] is what the user wanted when a dial of the camera had the say. */
class Note(val text: String, val again: (suspend () -> Unit)? = null)

/** A recipe of the collection. */
class Creation(val recipe: Recipe, val group: String, val by: String, val about: String)

/** One line of the list of the collection. */
@Serializable
private class Entry(val file: String, val group: String = "", val by: String = "", val about: String = "")

/** The user looks at a new recipe in a slot of the camera. [old] was in the slot, and [before] was in use. */
class Trial(val new: Recipe, val slot: Int, val old: Recipe?, val before: Choice?)

class Model(
    private val scope: CoroutineScope,
    private val folder: PlatformFile = FileKit.filesDir,
    private val save: suspend (PlatformFile) -> Unit = ::saveToPhotos,
    val phone: PhoneAlbum? = phoneAlbum(),
    private val share: suspend (PlatformFile) -> Unit = ::shareFile,
) {
    val prefs = MutableStateFlow(Prefs())
    val link = MutableStateFlow<Link>(Link.Off)
    val screen = MutableStateFlow(Screen.Connect)
    val found = MutableStateFlow<List<String>>(emptyList())
    val searching = MutableStateFlow(false)
    val note = MutableStateFlow<Note?>(null)

    /** Whether the app is on the screen, and how often a finger touched it. */
    val visible = MutableStateFlow(true)
    val touches = MutableStateFlow(0)
    private var windows = 0

    /** Nobody looks at the app. */
    private val idle = MutableStateFlow(false)

    /** The app leaves the camera alone, so that both batteries last longer. */
    val resting = MutableStateFlow(false)

    /** The files on the cards. */
    val files = MutableStateFlow<List<CameraFile>>(emptyList())
    private var filesOf: Pair<Camera, Int>? = null

    /** The files that wait for the way to the phone, and how much of the first one is there. */
    val queue = MutableStateFlow<List<CameraFile>>(emptyList())
    val progress = MutableStateFlow(0f)

    /** The recipes that the phone keeps. */
    val recipes = MutableStateFlow<List<Recipe>>(emptyList())

    /** The recipes that everybody gets. */
    val collection = MutableStateFlow<List<Creation>>(emptyList())
    val trial = MutableStateFlow<Trial?>(null)

    private var linkJob: Job? = null
    private val prefsFile = folder / "settings.json"
    private val lutFolder = folder / "luts"
    private val recipeFolder = folder / "recipes"
    private val collectionFolder = folder / "collection"
    private val sharedFolder = folder / "shared"
    private val toSave = Channel<Unit>(Channel.CONFLATED)

    /** Reads what the app remembers. Call it once, before the first screen. */
    suspend fun begin() = withContext(Dispatchers.IO) {
        lutFolder.createDirectories()
        recipeFolder.createDirectories()
        if (prefsFile.exists()) prefs.value = runCatching { json.decodeFromString<Prefs>(prefsFile.readString()) }.getOrDefault(prefs.value)
        prefsFile.writeString(json.encodeToString(prefs.value))
        speak(prefs.value.language)
        scope.launch {
            combine(visible, touches, prefs.map { it.restAfter }.distinctUntilChanged()) { visible, _, minutes -> if (visible) minutes.minutes else 1.seconds }
                .collectLatest { time ->
                    idle.value = false
                    if (time > 0.seconds) delay(time)
                    idle.value = time > 0.seconds
                }
        }
        scope.launch { for (change in toSave) withContext(Dispatchers.IO) { prefsFile.writeString(json.encodeToString(prefs.value)) } }
    }

    /** A window of the app comes, or goes. Android can start a new one before it stops the old one, so the last word alone does not count. */
    fun window(comes: Boolean) {
        windows += if (comes) 1 else -1
        visible.value = windows > 0
    }

    fun change(how: (Prefs) -> Prefs) {
        prefs.update(how)
        toSave.trySend(Unit)
    }

    /** Runs what the user asked for, and shows why it failed. */
    fun act(what: suspend () -> Unit): Job = scope.launch {
        try {
            what()
        } catch (e: CancellationException) {
            throw e
        } catch (e: OnTheDial) {
            note.value = Note(tr(e), again = what)
        } catch (e: Exception) {
            note.value = Note(words(e))
        }
    }

    private fun words(e: Exception) = when (e) {
        is CameraMessage -> tr(e)
        is PtpIp.NotAccepted ->
            if (e.busy) tr("Another device uses the camera")
            else tr("The camera does not know this phone. Choose the profile of Sightline on the camera, or make a new one")
        else -> tr("It did not work: %1", tr(e.message.orEmpty()))
    }

    // The way to the camera

    fun search() {
        if (searching.value) return
        scope.launch {
            searching.value = true
            found.value = emptyList()
            useCameraNetwork()
            val own = localAddresses()
            val limit = Semaphore(64)
            coroutineScope {
                for (net in own.map { it.substringBeforeLast('.') }.distinct()) for (last in 1..254) launch {
                    val host = "$net.$last"
                    if (host !in own && limit.withPermit { PtpIp.listens(host) }) found.update { it + host }
                }
            }
            searching.value = false
            if (own.isEmpty()) note.value = Note(tr("The phone is in no Wi-Fi, and its hotspot is off"))
            else if (found.value.isEmpty()) note.value = Note(tr("No camera answered. Is it in the same network, and may the app use the local network?"))
        }
    }

    fun connectTo(address: String) = startLink {
        val new = prefs.value.cameras.none { it.host == address }
        link.value = Link.Working(if (new) tr("Connecting. Press OK on the camera if it asks") else tr("Connecting"))
        try {
            stay(address, open(address, asks = new))
        } catch (e: MustPair) {
            link.value = Link.Pairing(address, e)
        }
    }

    /** The user compared the codes. After the pairing the camera wants its OK button, and then a new link. */
    fun answerPairing(pairing: Link.Pairing, same: Boolean) = startLink {
        link.value = Link.Working(tr("Press OK on the %1", pairing.question.camera))
        pairing.question.answer(same)
        if (same) stay(pairing.host, reopen(pairing.host, tries = 20)) else link.value = Link.Off
    }

    fun disconnect() = startLink { link.value = Link.Off }

    /** Takes the camera off the list. The identity stays, because the other cameras know the phone by it. */
    fun forget(camera: SavedCamera) {
        change { old -> old.copy(cameras = old.cameras.filter { it.host != camera.host }) }
        if ((link.value as? Link.On)?.host == camera.host) disconnect()
    }

    private fun startLink(what: suspend () -> Unit) {
        val before = linkJob
        linkJob = scope.launch {
            before?.cancel()
            (link.value as? Link.On)?.camera?.close()
            before?.join()
            try {
                what()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                link.value = Link.Off
                note.value = Note(words(e))
            }
        }
    }

    /** Cameras write addresses with zeros in front, like 010.000.000.075. */
    private suspend fun open(address: String, asks: Boolean = false): Camera {
        val host = address.substringBefore(':').trim().split('.').joinToString(".") { it.trimStart('0').ifEmpty { "0" } }
        val port = address.substringAfter(':', "").toIntOrNull() ?: PtpIp.PORT
        useCameraNetwork()
        try {
            return brands.connect(host, port, prefs.value.identity.map { it.toByte() }.toByteArray(), asks)
        } catch (e: Exception) {
            if (e is CameraMessage || e is MustPair || e is PtpIp.NotAccepted) throw e
            if (e is CancellationException && linkJob?.isCancelled == true) throw e
            throw CameraMessage("No camera answers at %1", host)
        }
    }

    /** A camera needs some seconds until it takes a new link. */
    private suspend fun reopen(address: String, tries: Int): Camera {
        repeat(tries - 1) {
            delay(3.seconds)
            try {
                return open(address)
            } catch (_: CameraMessage) {
            } catch (_: PtpIp.NotAccepted) {
            }
        }
        delay(3.seconds)
        return open(address)
    }

    /** Holds the link, and makes a new one when it breaks. */
    private suspend fun stay(address: String, first: Camera) {
        var camera = first
        change { old -> old.copy(cameras = listOf(SavedCamera(address, camera.name)) + old.cameras.filter { it.host != address }) }
        screen.value = Screen.View
        queue.value = emptyList() // it was for the camera before
        while (true) {
            link.value = Link.On(camera, address)
            coroutineScope {
                val work = launch { attend(camera) }
                camera.state.first { it.lost != null }
                work.cancel()
            }
            camera.close()
            val slept = resting.value
            if (slept) {
                link.value = Link.Working(tr("The camera sleeps"))
                idle.first { !it }
            }
            link.value = Link.Working(if (slept) tr("Press the shutter button of the camera halfway to wake it") else tr("The link broke. Connecting again"))
            camera = reopen(address, tries = if (slept) 30 else 6)
        }
    }

    /** What goes on by itself while a camera is there. It belongs to the link and not to a window, so that it runs only once. */
    private suspend fun attend(camera: Camera) = coroutineScope {
        launch {
            combine(idle, queue, camera.state.map { it.recording }) { idle, queue, recording -> idle && queue.isEmpty() && !recording }
                .distinctUntilChanged().collect {
                    resting.value = it
                    camera.rest(it)
                }
        }
        launch {
            combine(screen, queue, resting) { screen, queue, resting -> screen in setOf(Screen.View, Screen.Recipes) && queue.isEmpty() && !resting }
                .distinctUntilChanged().collect { camera.liveView(it) }
        }
        launch { prefs.map { it.quality }.distinctUntilChanged().collect { camera.quality(it) } }
        launch {
            camera.state.distinctUntilChanged { a, b -> a.noteNumber == b.noteNumber }.collect { it.note?.let { text -> note.value = Note(tr(text)) } }
        }
        launch { copyFiles(camera) }
        launch {
            combine(prefs.map { it.getMarked }, resting) { on, resting -> on && !resting }.distinctUntilChanged().collectLatest { on ->
                while (on) {
                    if (!camera.state.value.recording) try {
                        getMarked(camera)
                    } catch (_: LinkLost) {
                    } catch (_: Refused) {
                    }
                    delay(20.seconds)
                }
            }
        }
    }

    // Files

    /** Reads the list again if the camera wrote a file since the last time. */
    suspend fun readFiles(camera: Camera) {
        val now = camera to camera.state.value.newFiles
        if (now == filesOf) return
        files.value = camera.files()
        filesOf = now
    }

    private fun key(file: CameraFile) = "${file.name} ${file.date}"
    fun isSaved(file: CameraFile, prefs: Prefs) = key(file) in prefs.saved

    fun get(files: List<CameraFile>) = queue.update { old -> old + files.filter { it !in old } }

    fun delete(files: List<CameraFile>, from: Album) = act {
        try {
            from.delete(files)
        } finally {
            val gone = files - from.files.value.toSet()
            if (from == phone) change { old -> old.copy(saved = old.saved.filterNot { key -> gone.any { key.startsWith("${it.name} ") } }.toSet()) } // so it can come again
        }
    }

    /** Recipes at the newest photos only: each one costs the camera two answers. */
    private suspend fun getMarked(camera: Camera) =
        get(camera.files().filter { !it.video }.take(30).filter { !isSaved(it, prefs.value) && camera.marked(it) })

    private suspend fun copyFiles(camera: Camera) {
        while (true) {
            val file = queue.first { it.isNotEmpty() }.first()
            progress.value = 0f
            val copy = folder / file.name
            try {
                withContext(Dispatchers.IO) {
                    copy.sink().buffered().use { sink ->
                        camera.read(file) { part, done ->
                            sink.write(part)
                            progress.value = done
                        }
                    }
                    save(copy)
                }
                change { it.copy(saved = it.saved + key(file)) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: LinkLost) {
                return // the file stays in the queue for the next link
            } catch (e: Exception) {
                println("Sightline: ${file.name} was not copied: $e")
                note.value = Note(tr("%1 is not in your photos: %2", file.name, if (e is CameraMessage) tr(e) else e.message.orEmpty()))
            } finally {
                withContext(NonCancellable) { copy.delete(mustExist = false) }
            }
            queue.update { it - file }
            delay(1.milliseconds)
        }
    }

    // Recipes

    /** Reads the recipes of the phone, and the collection. */
    suspend fun readRecipes() = withContext(Dispatchers.IO) {
        recipes.value = recipeFolder.list().mapNotNull { file -> open { file.readBytes() } }.sortedBy { it.name.lowercase() }
        if (collection.value.isEmpty()) {
            val new = if ((collectionFolder / INDEX).exists()) creations { (collectionFolder / it).readBytes() } else emptyList()
            collection.value = (new + creations { Res.readBytes("files/recipes/$it") }).distinctBy { it.recipe.name }
        }
    }

    /** Null for a file that is damaged, or that is of no use here. */
    private suspend fun open(read: suspend () -> ByteArray) = try {
        recipeFiles.recipe(read())
    } catch (_: CameraMessage) {
        null
    }

    private suspend fun creations(read: suspend (name: String) -> ByteArray): List<Creation> =
        json.decodeFromString<List<Entry>>(read(INDEX).decodeToString()).filter { FILE_NAME.matches(it.file) }
            .mapNotNull { entry -> open { read(entry.file) }?.let { Creation(it, entry.group, entry.by, entry.about) } }

    /** Gets the collection of today from the internet. */
    fun renewCollection() = act {
        val old = collection.value.map { it.recipe }
        val files = mutableMapOf<String, ByteArray>()
        val new = try {
            creations { name -> download("$COLLECTION/$name").also { files[name] = it } }
        } catch (e: IOException) {
            println("Sightline: no collection: $e")
            throw CameraMessage("The collection is on GitHub, and the phone cannot reach it now")
        }
        withContext(Dispatchers.IO) {
            collectionFolder.createDirectories()
            for ((name, bytes) in files) (collectionFolder / name).write(bytes)
        }
        collection.value = (new + collection.value).distinctBy { it.recipe.name }
        val more = new.count { it.recipe !in old }
        note.value = Note(if (more == 0) tr("There are no new recipes") else if (more == 1) tr("One new recipe") else tr("%1 new recipes", more))
    }

    fun addRecipes(files: List<PlatformFile>, camera: Camera?) = act {
        var problem: String? = null
        for (file in files) try {
            val bytes = withContext(Dispatchers.IO) { file.readBytes() }
            keep(camera?.recipes?.recipe(bytes) ?: recipeFiles.recipe(bytes))
        } catch (e: CameraMessage) {
            problem = if (files.size == 1) tr(e) else "${file.name}: ${tr(e)}"
        }
        problem?.let { note.value = Note(it) }
    }

    /** Hands the recipe to another app, as a file that other cameras and programs read. */
    fun share(recipe: Recipe) = act {
        val name = recipe.name.map { if (it.isLetterOrDigit() || it in "-_ ") it else '-' }.joinToString("")
        val file = sharedFolder / "$name.${recipeFiles.endings.first()}"
        withContext(Dispatchers.IO) {
            sharedFolder.createDirectories()
            file.write(recipeFiles.file(recipe))
        }
        share(file)
    }

    private fun file(recipe: Recipe) = recipeFolder / recipe.data.contentHashCode().toHexString()

    /** Puts the recipe on the phone, unless it is there already. */
    suspend fun keep(recipe: Recipe) {
        if (recipe in recipes.value) return
        withContext(Dispatchers.IO) { file(recipe).write(recipe.data) }
        recipes.update { old -> (old + recipe).sortedBy { it.name.lowercase() } }
    }

    /** Puts the recipe into a slot of the camera and uses it there, so that the live picture shows it. The phone keeps the old one. */
    fun tryOut(recipe: Recipe, slot: Int, camera: Camera) = act {
        val slots = camera.recipes ?: return@act
        val state = camera.state.value
        val old = state.recipes[slot]
        if (old != null) keep(old)
        trial.value = Trial(recipe, slot, old, state.settings[Setting.Look]?.current)
        slots.put(slot, recipe)
        slots.use(slot)
    }

    /** All is as it was before the trial, but a slot that was empty keeps the new recipe. */
    fun undo(trial: Trial, camera: Camera) = act {
        trial.old?.let { camera.recipes?.put(trial.slot, it) }
        trial.before?.let { camera.set(Setting.Look, it) }
        this.trial.value = null
    }

    fun forget(recipe: Recipe) = act { drop(recipe) }

    /** Keeps what the user made, in the place of an [old] one with the same name. */
    fun save(recipe: Recipe, old: Recipe?) = act {
        keep(recipe)
        if (old != null && old != recipe) drop(old)
    }

    private suspend fun drop(recipe: Recipe) {
        withContext(Dispatchers.IO) { file(recipe).delete() }
        recipes.update { it - recipe }
    }

    // LUTs

    /** Null for the LUT of the app, which fits only N-Log. */
    suspend fun lut(name: String?): Lut = withContext(Dispatchers.IO) {
        name?.let { runCatching { Lut.parse((lutFolder / it).readString()) }.getOrNull() } ?: Lut.nLogToRec709
    }

    fun addLut(file: PlatformFile, name: String) = act {
        val text = withContext(Dispatchers.IO) { file.readString() }
        Lut.parse(text)
        withContext(Dispatchers.IO) { (lutFolder / name).writeString(text) }
        change { it.copy(lut = name, tools = it.tools + Tool.Lut) }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        const val COLLECTION = "https://raw.githubusercontent.com/zhengnanli/sightline-recipes/main/recipes"
        const val INDEX = "index.json"
        val FILE_NAME = Regex("[A-Za-z0-9_-]{1,40}\\.${recipeFiles.endings.first()}")
    }
}
