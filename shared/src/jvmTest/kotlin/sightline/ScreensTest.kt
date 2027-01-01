package sightline

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.name
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.compose.resources.decodeToImageBitmap
import sightline.camera.CameraFile
import sightline.camera.Detail
import sightline.camera.Setting
import sightline.ui.App

/** Runs the whole app without a window against tools/fake_zf.py, and saves its screens in shared/build/screens. The classes run side by side. */
abstract class Screens {
    protected val folder = createTempDirectory("sightline").toFile()
    protected var light = false
    protected var night = false
    protected var code = "en"
    protected val livePicture = "Live picture. Tap to focus"
    protected val photos = java.util.concurrent.CopyOnWriteArrayList<String>()
    protected val phone = FolderAlbum(createTempDirectory("sightline-phone").toFile())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    protected val out = File(System.getProperty("root"), "shared/build/screens").apply { mkdirs() }

    @AfterTest
    fun clean() {
        scope.cancel()
        folder.deleteRecursively()
        phone.folder.deleteRecursively()
    }

    protected fun model(share: (PlatformFile) -> Unit = {}): Model {
        FileKit.init(appId = "sightline-test", filesDir = folder, cacheDir = folder)
        return Model(scope, PlatformFile(folder), phone = phone, save = {
            photos += it.name
            File(folder, it.name).copyTo(File(phone.folder, it.name))
        }, share = share).also { runBlocking { it.begin() } }.also { model ->
            model.change { it.copy(appearance = if (night) Appearance.Night else if (light) Appearance.Light else Appearance.Dark, language = code) }
            runBlocking { speak(code) }
        }
    }

    protected inner class Phone(model: Model, wide: Boolean) : AutoCloseable {
        /** Like the main thread of a phone: what the model reports from its threads waits until no frame is drawn. */
        private val work = ConcurrentLinkedQueue<Runnable>()
        private val thread = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                work += block
            }
        }
        private val scene = ImageComposeScene(if (wide) 2400 else 1080, if (wide) 1080 else 2400, Density(2.625f), coroutineContext = thread) { App(model) }
        private var time = 0L

        fun run(seconds: Double) {
            val end = System.nanoTime() + (seconds * 1e9).toLong()
            while (System.nanoTime() < end) {
                time = System.nanoTime()
                while (true) (work.poll() ?: break).run()
                scene.render(time).close()
                Thread.sleep(10)
            }
        }

        fun save(name: String) = scene.render(time).use {
            File(out, "$name.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

        override fun close() = scene.close()
    }

    protected suspend fun Model.connected() = withTimeout(10.seconds) { (link.first { it is Link.On } as Link.On).camera }

    /** The app in a window, for fingers. What the model reports from its threads waits until no frame is drawn, as on the main thread of a phone. */
    @OptIn(ExperimentalTestApi::class)
    protected fun window(width: Int, height: Int, time: Duration, test: suspend ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width, height, effectContext = StandardTestDispatcher(), testTimeout = time, block = test)

    /** The camera has 6 seconds, and the app has 6 seconds of its own clock. That one goes on with each frame, and a slow computer draws only a few in a second. */
    @OptIn(ExperimentalTestApi::class)
    protected fun ComposeUiTest.waitFor(name: String = "", what: () -> Boolean) {
        val end = System.nanoTime() + 6_000_000_000
        val frames = mainClock.currentTime + 6000
        while (!what()) {
            check(System.nanoTime() < end || mainClock.currentTime < frames) { "It took too long: $name" }
            mainClock.advanceTimeByFrame()
            Thread.sleep(10)
        }
        mainClock.advanceTimeByFrame()
    }

    /** Taps the first of these words that is on the screen, once it is there and stands still. What moves away under the finger takes no tap. */
    @OptIn(ExperimentalTestApi::class)
    protected fun ComposeUiTest.tap(text: String) {
        var before: Offset? = null
        var still = 0
        waitFor(text) { // a note slides in, and a menu grows
            val now = onAllNodes(hasText(text)).fetchSemanticsNodes().firstOrNull()?.positionInRoot
            still = if (now != null && now.y >= 0 && now == before) still + 1 else 0
            before = now
            still == 5 // one frame is not enough, because a movement starts a frame late
        }
        onAllNodes(hasText(text)).onFirst().performClick()
    }

    @OptIn(ExperimentalTestApi::class)
    protected fun ComposeUiTest.press(name: String) {
        waitFor(name) { onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().isNotEmpty() }
        onAllNodes(hasContentDescription(name)).onFirst().performClick()
    }

    /** Draws [frames] first, so that what moves comes to rest. While a real clock runs they have to be few, because 40 take seconds on a slow computer. */
    @OptIn(ExperimentalTestApi::class)
    protected fun ComposeUiTest.shot(name: String, frames: Int = 40) {
        repeat(frames) { mainClock.advanceTimeByFrame() }
        javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    protected fun screens(wide: Boolean, name: String = if (wide) "wide" else "tall") = runBlocking<Unit> {
        val form = name
        Fake().use { fake ->
            val model = model()
            Phone(model, wide).use { phone ->
                phone.run(0.3)
                phone.save("connect-$form")
                model.connectTo("127.0.0.1:${fake.port}")
                val camera = model.connected()
                phone.run(2.5)
                phone.save("view-$form")
                model.act { camera.record(true) }
                model.change { it.copy(tools = setOf(Tool.FalseColor, Tool.Zebra, Tool.FrameLines, Tool.Scope, Tool.Sound), scope = sightline.picture.Scope.Parade) }
                phone.run(1.5)
                phone.save("view-falsecolor-$form")
                model.act { camera.record(false) }
                model.change { it.copy(tools = setOf(Tool.Peaking, Tool.Grid, Tool.Scope), scope = sightline.picture.Scope.Histogram) }
                phone.run(1.5)
                phone.save("view-peaking-$form")
                for (screen in listOf(Screen.Control, Screen.Gallery, Screen.Settings, Screen.Connect)) {
                    model.screen.value = screen
                    phone.run(1.2)
                    phone.save("${screen.name.lowercase()}-$form".replace("connect", "connected"))
                }
            }
        }
    }
}

class WideScreensTest : Screens() {
    @Test
    fun wide() = screens(wide = true)
}

/** The same screens with the light colors. */
class LightScreensTest : Screens() {
    @Test
    fun theLightOnes() {
        light = true
        screens(wide = false, name = "light")
    }

    @Test
    fun theLightWideOnes() {
        light = true
        screens(wide = true, name = "light-wide")
    }
}

/** All is dark red: the pages, the live picture with its false color, and the photos. */
class NightScreensTest : Screens() {
    @Test
    fun allInRed() {
        night = true
        screens(wide = false, name = "night")
        screens(wide = true, name = "night-wide")
        for (file in out.listFiles()!!.filter { it.name.contains("night") }) {
            val picture = javax.imageio.ImageIO.read(file)
            val pixels = picture.getRGB(0, 0, picture.width, picture.height, null, 0, picture.width)
            assertTrue(pixels.all { it and 0xFFFF == 0 }, "${file.name} has green or blue")
            assertTrue(pixels.any { it shr 16 and 0xFF > 100 }, "${file.name} is black")
        }
    }
}

class TallScreensTest : Screens() {
    @Test
    fun tall() = screens(wide = false)
}

/** Cameras that take no recipes, with a dial for the mode. */
class OtherBrandsTest : Screens() {
    @Test
    fun canon() = look("Canon", Fake("--dial", model = "eos"), mode = "Av")

    @Test
    fun sony() = look("Sony", Fake(model = "sony"), mode = "A")

    @OptIn(ExperimentalTestApi::class)
    private fun look(brand: String, camera: Fake, mode: String) = camera.use { fake ->
        val model = model()
        val name = brand.lowercase()
        window(1080, 2400, 60.seconds) {
            mainClock.autoAdvance = false
            setContent { CompositionLocalProvider(LocalDensity provides Density(2.625f)) { App(model) } }
            tap(brand)
            shot("connect-$name-tall")
            model.connectTo("127.0.0.1:${fake.port}")
            val camera = runBlocking { model.connected() }
            press(livePicture)
            waitFor { camera.state.value.zooms == 2 }
            shot("view-$name-tall")
            // The dial has the mode, and the app asks before it takes it
            tap("M")
            tap(mode)
            tap("Let the phone set it")
            waitFor { camera.state.value.label(Setting.Mode) == mode }
            for (screen in listOf(Screen.Control, Screen.Gallery, Screen.Recipes, Screen.Connect)) {
                model.screen.value = screen
                if (screen == Screen.Gallery) waitFor { onAllNodes(hasText("RAW", substring = true)).fetchSemanticsNodes().isNotEmpty() }
                Thread.sleep(500)
                shot("${screen.name.lowercase()}-$name-tall".replace("connect", "connected"))
            }
        }
    }
}

class FingersTest : Screens() {
    @Test
    fun pairing() = runBlocking<Unit> {
        Fake("--pair").use { fake ->
            val model = model()
            model.connectTo("127.0.0.1:${fake.port}")
            val question = withTimeout(10.seconds) { model.link.first { it is Link.Pairing } } as Link.Pairing
            Phone(model, wide = true).use {
                it.run(0.5)
                it.save("connect-pairing-wide")
            }
            model.answerPairing(question, true)
            model.connected()
            assertEquals(Screen.View, model.screen.value)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun fingers() = Fake().use { fake ->
        val model = model()
        model.connectTo("127.0.0.1:${fake.port}")
        val camera = runBlocking { model.connected() }
        window(915, 412, 40.seconds) {
            mainClock.autoAdvance = false // the live picture never rests
            setContent { App(model) }
            val label = { setting: Setting -> camera.state.value.label(setting) }

            // The aperture is free
            tap("f/4")
            tap("f/3.5")
            waitFor { label(Setting.Aperture) == "f/3.5" }

            // The ISO is on a dial of the camera, until the phone may set it
            tap("1600")
            tap("2000")
            waitFor { model.note.value != null }
            assertEquals("1600", label(Setting.Iso))
            tap("Let the phone set it")
            waitFor { label(Setting.Iso) == "2000" }

            onNodeWithContentDescription("Record").performClick()
            waitFor { camera.state.value.recording }
            onNodeWithContentDescription("Stop recording").performClick()
            waitFor { !camera.state.value.recording }

            tap("Gallery")
            waitFor { model.files.value.size == 11 }
            tap("Get 3 new")
            waitFor { photos.size == 3 }

            // Two files are rated or protected on the camera
            model.change { it.copy(getMarked = true) }
            waitFor { photos.size == 5 }

            tap("View")
            waitFor { onAllNodes(hasContentDescription(livePicture)).fetchSemanticsNodes().isNotEmpty() && camera.frame.value != null }
            onNodeWithContentDescription(livePicture).performTouchInput { click(percentOffset(0.25f, 0.5f)) }
            waitFor { (camera.frame.value?.boxes?.single()?.x ?: 1f) < 0.26f }
        }
        assertEquals(setOf("DSC_0421.MOV", "DSC_0420.JPG", "DSC_0419.JPG", "DSC_0417.JPG", "DSC_0414.JPG"), photos.toSet())
        assertEquals(setOf("luts", "recipes", "settings.json"), folder.list()!!.toSet(), "the copies are gone after the way to the photos")
    }

    /** The letters are 30% larger here, because those of an iPhone are wider than those of this computer. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theLivePictureFollowsTheDial() = Fake("--photo").use { fake ->
        val model = model()
        model.connectTo("127.0.0.1:${fake.port}")
        val camera = runBlocking { model.connected() }
        val label = { setting: Setting -> camera.state.value.label(setting) }
        fun brightness() = camera.frame.value!!.jpeg.decodeToImageBitmap().let { picture ->
            IntArray(picture.width * picture.height).also(picture::readPixels).let { all -> all.sumOf { (it shr 8 and 0xFF).toLong() } / all.size }
        }
        window(393, 852, 60.seconds) {
            mainClock.autoAdvance = false
            setContent { CompositionLocalProvider(LocalDensity provides Density(1f, 1.3f)) { App(model) } }

            // A dial of the camera has the say: the app asks once, when the hand lets go
            tap("1/250")
            waitFor { onAllNodes(hasText("1/320")).fetchSemanticsNodes().isNotEmpty() }
            val dial = { onAllNodes(hasText("1/250")).onFirst() } // it is above the box with the value
            val notch = onAllNodes(hasText("1/320")).onFirst().fetchSemanticsNode().run { positionInRoot.x + size.width / 2f } - 196.5f
            dial().performTouchInput { down(center); repeat(8) { moveBy(Offset(-notch / 4, 0f)) } }
            repeat(60) { waitFor { true } }
            assertEquals(null, model.note.value)
            assertEquals("1/250", label(Setting.Shutter))
            onRoot().performTouchInput { up() }
            tap("Let the phone set it")
            waitFor { label(Setting.Shutter) != "1/250" }

            // The hand stays on the dial, and the picture gets darker
            waitFor { camera.state.value.phoneHasDials }
            repeat(150) { waitFor { true } }
            val before = brightness()
            val start = label(Setting.Shutter)!!
            onAllNodes(hasText(start)).onFirst().performTouchInput { down(center); repeat(20) { moveBy(Offset(-notch / 5, 0f)) } }
            waitFor { label(Setting.Shutter) !in listOf(start, "1/500") }
            waitFor { brightness() < before / 2 }
            shot("dial-shutter-tall")
            val labels = onAllNodes(hasText("1/", substring = true)).fetchSemanticsNodes()
            for (node in labels) {
                val texts = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action!!(texts)
                assertTrue(!texts.single().isLineEllipsized(0), "${texts.single().layoutInput.text} is cut off")
            }
            assertTrue(labels.size > 4)
            onRoot().performTouchInput { up() }
            repeat(200) { waitFor { true } }
            val last = label(Setting.Shutter)!!
            assertEquals(2, onAllNodes(hasText(last)).fetchSemanticsNodes().size, "the dial and the box agree")
            assertEquals(null, model.note.value)

            tap("f/2.8")
            waitFor { onAllNodes(hasText("f/3.2")).fetchSemanticsNodes().isNotEmpty() }
            shot("dial-aperture-tall")
            tap("f/3.2")
            waitFor { label(Setting.Aperture) == "f/3.2" }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun forgetACamera() = Fake().use { fake ->
        val model = model()
        val here = "127.0.0.1:${fake.port}"
        val other = SavedCamera("10.0.0.9", "Other")
        model.change { it.copy(cameras = listOf(other)) }
        val identity = model.prefs.value.identity
        model.connectTo(here)
        val name = runBlocking { model.connected() }.name
        window(412, 915, 40.seconds) {
            mainClock.autoAdvance = false
            setContent { App(model) }
            waitFor { model.prefs.value.cameras == listOf(SavedCamera(here, name), other) }

            // The connected one
            tap("Connect")
            tap("Forget this camera")
            shot("forget-tall")
            tap("Keep")
            assertEquals(2, model.prefs.value.cameras.size)
            tap("Forget this camera")
            tap("Forget")
            waitFor { model.link.value == Link.Off && model.prefs.value.cameras == listOf(other) }

            // One on the list
            press("Forget Other")
            tap("Keep")
            assertEquals(listOf(other), model.prefs.value.cameras)
            shot("cameras-tall")
            press("Forget Other")
            tap("Forget")
            waitFor { model.prefs.value.cameras.isEmpty() }
            assertEquals(Link.Off, model.link.value, "the bin does not connect")
            assertEquals(identity, model.prefs.value.identity)

            // It comes back
            model.connectTo(here)
            waitFor { model.link.value is Link.On && model.prefs.value.cameras == listOf(SavedCamera(here, name)) }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theButtonTakesPhotosForAsLongAsItIsDown() = Fake("--photo").use { fake ->
        val model = model()
        model.connectTo("127.0.0.1:${fake.port}")
        val camera = runBlocking { model.connected() }
        runBlocking { camera.set(Setting.Release, camera.state.value.settings.getValue(Setting.Release).choices.first { it.label == "Continuous L" }) }
        window(915, 412, 40.seconds) {
            mainClock.autoAdvance = false
            setContent { App(model) }
            val button = { onNodeWithContentDescription("Hold to take photos") }
            waitFor { onAllNodes(hasContentDescription("Hold to take photos")).fetchSemanticsNodes().isNotEmpty() }
            button().performTouchInput { down(center) }
            waitFor { camera.state.value.newFiles >= 6 }
            button().performTouchInput { moveBy(Offset(-300f, 0f)) } // the finger slides off
            val count = camera.state.value.newFiles
            waitFor { camera.state.value.newFiles >= count + 4 }
            button().performTouchInput { up() }
            Thread.sleep(600)
            val last = camera.state.value.newFiles
            Thread.sleep(400)
            assertEquals(last, camera.state.value.newFiles, "the camera still takes photos")
        }
    }
}

class CountdownTest : Screens() {
    /** The ring of the shutter button: first the self-timer, and then the exposure. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theShutterButtonCountsDown() = Fake("--photo").use { fake ->
        val model = model()
        model.connectTo("127.0.0.1:${fake.port}")
        val camera = runBlocking { model.connected() }
        runBlocking {
            camera.takeDials(true)
            camera.set(Setting.Shutter, camera.state.value.settings.getValue(Setting.Shutter).choices.first { it.label == "5\"" })
        }
        window(1080, 2400, 60.seconds) {
            mainClock.autoAdvance = false
            setContent { CompositionLocalProvider(LocalDensity provides Density(2.625f)) { App(model) } }
            val stop = hasContentDescription("Stop the self-timer")
            waitFor("live") { camera.frame.value != null && camera.state.value.meter != null }
            press("Self-timer")
            waitFor("2 s") { model.prefs.value.timer == 2 }

            // A second tap stops it
            press("Take a photo")
            press("Stop the self-timer")
            val end = System.nanoTime() + 2_500_000_000
            waitFor("nothing") { System.nanoTime() > end }
            assertEquals(null, camera.state.value.exposes)
            assertEquals(0, camera.state.value.newFiles)

            press("Take a photo")
            waitFor("waits") { onAllNodes(stop).fetchSemanticsNodes().isNotEmpty() }
            shot("countdown-timer-tall", frames = 3)
            waitFor("exposure") { camera.state.value.exposes != null }
            val later = System.nanoTime() + 1_500_000_000
            waitFor("later") { System.nanoTime() > later }
            shot("countdown-exposure-tall", frames = 3)
            waitFor("photo") { camera.state.value.newFiles == 2 && camera.state.value.exposes == null } // one on each card
            waitFor("button") { onAllNodes(hasText("5")).fetchSemanticsNodes().isEmpty() }
            shot("countdown-after-tall")
        }
    }
}

/** The photos of the phone, for the tests: a folder. */
class FolderAlbum(val folder: File) : PhoneAlbum {
    override val files = MutableStateFlow(emptyList<CameraFile>())
    private fun of(file: CameraFile) = File(folder, file.name)
    override suspend fun read() {
        files.value = folder.listFiles()!!.sortedBy { it.name }.map { CameraFile(it.name.hashCode().toLong(), it.name, "20261230T120000") }
    }
    override suspend fun size(file: CameraFile) = of(file).length()
    override suspend fun preview(file: CameraFile, detail: Detail) = bytes(file).decodeToImageBitmap()
    override suspend fun focusOf(file: CameraFile) = focusIn(bytes(file))
    override suspend fun bytes(file: CameraFile) = of(file).readBytes()
    override suspend fun add(name: String, jpeg: ByteArray) {
        File(folder, name).writeBytes(jpeg)
        read()
    }
    override suspend fun delete(files: List<CameraFile>) {
        for (file in files) of(file).delete()
        read()
    }
    override suspend fun share(files: List<CameraFile>) {}
    override suspend fun play(file: CameraFile) {}
}

class PhotosTest : Screens() {
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun getEditAndDelete() = Fake().use { fake ->
        val model = model()
        model.connectTo("127.0.0.1:${fake.port}")
        runBlocking { model.connected() }
        window(915, 412, 40.seconds) {
            mainClock.autoAdvance = false
            setContent { App(model) }
            tap("Gallery")
            press("DSC_0420.JPG")
            tap("Get")
            waitFor { photos.size == 1 }
            press("Back")
            tap("Phone")
            waitFor { onAllNodes(hasText("1 file")).fetchSemanticsNodes().isNotEmpty() }
            press("DSC_0420.JPG")
            tap("Edit")
            press("The photo") // it is there
            tap("Turn")
            tap("Crop")
            tap("1:1")
            tap("Exposure")
            tap("+0.3")
            repeat(60) { mainClock.advanceTimeByFrame() }
            shot("edit-wide")
            tap("Save a copy")
            waitFor { phone.files.value.size == 2 }
            waitFor { onAllNodes(hasContentDescription("The photo")).fetchSemanticsNodes().isEmpty() }
            val old = runBlocking { phone.preview(phone.files.value.first { it.name == "DSC_0420.JPG" }, Detail.Full) }
            val new = runBlocking { phone.preview(phone.files.value.first { it.name == "DSC_0420 edited.jpg" }, Detail.Full) }
            assertEquals(old.height, new.width)
            assertEquals(old.height, new.height)

            // On the phone, and then on the camera
            press("Delete")
            tap("Delete")
            waitFor { phone.files.value.map { it.name } == listOf("DSC_0420 edited.jpg") }
            model.note.value = null // it covers the button for some seconds
            repeat(40) { mainClock.advanceTimeByFrame() }
            tap("Camera")
            waitFor { model.files.value.size == 10 }
            val pinch = { from: Float, to: Float -> onNodeWithContentDescription("The files").performTouchInput {
                pinch(center - Offset(from, 0f), center - Offset(to, 0f), center + Offset(from, 0f), center + Offset(to, 0f), durationMillis = 200)
            } }
            pinch(200f, 60f)
            waitFor { model.prefs.value.tiles == -2 }
            press("DSC_0412.JPG")
            press("Delete")
            shot("delete-wide")
            tap("Delete with RAW")
            waitFor { model.files.value.size == 8 }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun recipesAndFocus() = Fake("--photo").use { fake ->
        val model = model()
        model.connectTo("127.0.0.1:${fake.port}")
        val camera = runBlocking { model.connected() }
        val recipes = { camera.state.value.recipes.map { it?.name } }
        window(480, 1700, 40.seconds) {
            mainClock.autoAdvance = false
            setContent { App(model) }
            // The quick settings, on the picture
            waitFor { camera.frame.value != null }
            tap("Picture")
            tap("Saturation")
            tap("+0.5")
            waitFor { camera.state.value.tuned }
            waitFor { onAllNodes(hasText("Reset")).fetchSemanticsNodes().isNotEmpty() }
            tap("Info")
            waitFor { Tool.Info !in model.prefs.value.tools }
            press("Magnify at the focus point")
            waitFor { camera.frame.value!!.zoom > 2 }
            shot("tuning-tall")
            tap("Reset")
            waitFor { !camera.state.value.tuned }

            // A recipe goes to the phone, into another slot, and out again
            tap("Recipes")
            tap("Camera")
            tap("C-1  Velvet")
            waitFor { camera.state.value.recipeInUse == 0 }
            tap("Copy to my recipes")
            waitFor { model.recipes.value.size == 1 }
            shot("recipes-camera-tall")
            tap("My recipes")
            waitFor { onAllNodes(hasText("Velvet")).fetchSemanticsNodes().size == 2 } // the name of the one in use, and the card
            onAllNodes(hasText("Velvet")).onLast().performClick()
            waitFor { onAllNodes(hasText("Try on the camera")).fetchSemanticsNodes().isNotEmpty() }
            tap("Try on the camera")
            tap("C-2  replaces Soft Portrait")
            waitFor { recipes()[1] == "Velvet" && camera.state.value.recipeInUse == 1 }
            assertEquals(listOf("Soft Portrait", "Velvet"), model.recipes.value.map { it.name }, "the phone keeps the old one")
            shot("recipes-tall")
            tap("Put the old one back")
            waitFor { recipes()[1] == "Soft Portrait" && camera.state.value.recipeInUse == 0 }

            // The one in use leaves the camera, and the phone keeps its own
            tap("Camera")
            tap("C-1  Velvet")
            tap("In use on the camera")
            press("Delete")
            waitFor { onAllNodes(hasText("It goes away from the camera. The phone keeps its own.")).fetchSemanticsNodes().isNotEmpty() }
            shot("recipes-delete-tall")
            tap("Delete")
            waitFor { recipes()[0] == null && camera.state.value.label(Setting.Look) == "Standard" }
            assertTrue("Velvet" in model.recipes.value.map { it.name })

            // The focus of a photo
            tap("Gallery")
            press("DSC_0420.JPG")
            press("Check the focus")
            Thread.sleep(700)
            shot("focus-tall")
        }
    }

    @Test
    fun theLivePictureRestsWhenNobodyLooks() = Fake().use { fake ->
        runBlocking<Unit> {
            val model = model()
            model.window(comes = true)
            model.connectTo("127.0.0.1:${fake.port}")
            val camera = model.connected()
            withTimeout(5.seconds) { camera.frame.first { it != null } }
            model.window(comes = true) // Android starts a new window, and then it stops the old one
            model.window(comes = false)
            delay(2.seconds)
            assertEquals(false, model.resting.value, "somebody still looks at the new window")
            model.window(comes = false)
            withTimeout(5.seconds) { camera.frame.first { it == null } }
            assertEquals(true, model.resting.value)
            model.window(comes = true)
            withTimeout(5.seconds) { camera.frame.first { it != null } }
            model.window(comes = false)
            withTimeout(5.seconds) { model.resting.first { it } }
            fake.close() // the camera goes to standby
            withTimeout(15.seconds) { model.link.first { it == Link.Working("The camera sleeps") } }
        }
    }
}

class WindowsTest : Screens() {
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theScopeStaysWhereTheFingerPutsIt() = Fake().use { fake ->
        val model = model()
        model.connectTo("127.0.0.1:${fake.port}")
        runBlocking { model.connected() }
        window(915, 412, 40.seconds) {
            mainClock.autoAdvance = false
            setContent { App(model) }
            val scope = hasContentDescription("Scope of the picture")
            waitFor("all is there") { listOf(scope, hasContentDescription("Exposure meter")).all { onAllNodes(it).fetchSemanticsNodes().isNotEmpty() } }
            val place = { onNode(scope).fetchSemanticsNode().positionInRoot }
            val home = place()
            onNode(scope).performTouchInput {
                down(center)
                repeat(10) { moveBy(Offset(-30f, -12f)) }
                up()
            }
            waitFor { model.prefs.value.places.isNotEmpty() }
            repeat(5) { mainClock.advanceTimeByFrame() }
            val moved = place()
            assertEquals(-300f, moved.x - home.x, 25f) // the first part of the way only starts to pull
            assertEquals(-120f, moved.y - home.y, 25f)

            // Out of the picture is not possible
            onNode(scope).performTouchInput {
                down(center)
                repeat(10) { moveBy(Offset(-90f, 0f)) }
                up()
            }
            waitFor { model.prefs.value.places.getValue("scope wide").x == 0f }

            onNode(scope).performTouchInput { doubleClick() }
            waitFor { model.prefs.value.places.isEmpty() }
            waitFor { place() == home }
        }
    }
}

class CopyTest : Screens() {
    /** On a phone, the app can be open twice. Both windows then show the same model. */
    @Test
    fun twoWindowsCopyAPhotoOnce() = Fake("--photo").use { fake ->
        val model = model()
        Phone(model, wide = true).use { one ->
            Phone(model, wide = false).use { two ->
                model.connectTo("127.0.0.1:${fake.port}")
                val camera = runBlocking { model.connected() }
                one.run(0.5)
                two.run(0.5)
                val some = runBlocking { camera.files() }.filter { !it.video }.take(3)
                model.get(some)
                repeat(8) {
                    one.run(0.1)
                    two.run(0.1)
                }
                runBlocking { withTimeout(5.seconds) { model.queue.first { it.isEmpty() } } }
                assertEquals(some.map { it.name }, photos.toList())
                assertEquals(null, model.note.value?.text)
            }
        }
    }

    @Test
    fun aCopyGoesOnAfterTheLinkBroke() = runBlocking<Unit> {
        val model = model()
        val first = Fake("--photo", "--delay", "0.05")
        model.connectTo("127.0.0.1:${first.port}")
        val all = model.connected().files().filter { !it.video }
        model.get(all)
        withTimeout(10.seconds) { model.queue.first { it.size == all.size - 1 } }
        first.close()
        Fake("--photo", port = first.port).use {
            withTimeout(25.seconds) { model.queue.first { it.isEmpty() } }
            assertEquals(all.map { it.name }, photos.toList())
        }
    }
}
