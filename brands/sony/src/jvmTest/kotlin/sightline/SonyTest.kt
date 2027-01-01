package sightline

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import sightline.camera.Camera
import sightline.camera.CameraMessage
import sightline.camera.CameraState
import sightline.camera.Detail
import sightline.camera.FocusBox
import sightline.camera.Frame
import sightline.camera.OnTheDial
import sightline.camera.Setting
import sightline.camera.connect
import sightline.sony.Sony

/** The whole way over the network to tools/fake_sony.py, which does not share code with the app. It breaks the link at a command that could crash a real camera. */
class SonyTest {
    private val fakes = mutableListOf<Fake>()

    @AfterTest
    fun stop() = fakes.forEach { it.close() }

    private suspend fun open(vararg options: String): Camera = open(Fake(*options, model = "sony").also { fakes += it })
    private suspend fun open(fake: Fake) = listOf(Sony).connect("127.0.0.1", fake.port, ByteArray(16) { it.toByte() })
    private suspend fun Camera.wait(what: (CameraState) -> Boolean) = withTimeout(5.seconds) { state.first(what) }
    private suspend fun Camera.picture(what: (Frame) -> Boolean = { true }) = withTimeout(9.seconds) { frame.first { it != null && what(it) }!! }
    private fun Camera.labels(setting: Setting) = state.value.settings.getValue(setting).choices.map { it.label }
    private suspend fun Camera.choose(setting: Setting, label: String) = set(setting, state.value.settings.getValue(setting).choices.first { it.label == label })
    private fun width(jpeg: ByteArray) = javax.imageio.ImageIO.read(jpeg.inputStream()).width

    @Test
    fun settings() = runBlocking {
        val camera = open()
        assertEquals("Sony ILCE-7M5", camera.name)
        val shown = listOf(
            Setting.Mode to "M", Setting.Aperture to "f/5.6", Setting.Shutter to "1/125", Setting.Iso to "400", Setting.WhiteBalance to "Auto", Setting.FileType to "RAW + JPEG",
            Setting.FrameSize to "L", Setting.Look to "Standard", Setting.ImageArea to "3:2", Setting.FocusMode to "AF-S", Setting.FocusArea to "Spot M", Setting.Metering to "Multi",
            Setting.Stabilizer to "On", Setting.Release to "Single", Setting.ShutterType to "Mechanical",
        )
        assertEquals(shown, shown.map { it.first to camera.state.value.label(it.first) })
        assertEquals(shown.map { it.first }.toSet(), camera.state.value.settings.keys, "the compensation is off in M, and the color temperature with an automatic white balance")
        assertEquals(67, camera.state.value.battery)
        assertEquals(1099, camera.state.value.shotsLeft)
        assertEquals(listOf("Auto", "50", "64", "80", "100"), camera.labels(Setting.Iso).take(5))
        assertEquals(listOf("Bulb", "30\"", "25\"") + listOf("0.5\"", "0.4\"", "1/3", "1/4"), camera.labels(Setting.Shutter).run { take(3) + subList(19, 23) })

        for ((setting, label) in listOf(Setting.Iso to "800", Setting.FileType to "RAW", Setting.Look to "Vivid 2")) {
            camera.choose(setting, label)
            assertEquals(label, camera.state.value.label(setting))
        }
        camera.choose(Setting.WhiteBalance, "Color temperature")
        camera.wait { Setting.Kelvin in it.settings }
        camera.choose(Setting.Kelvin, "3200 K")
        assertEquals("3200 K", camera.state.value.label(Setting.Kelvin))
        camera.close()
    }

    @Test
    fun theDialsDecide() = runBlocking {
        val camera = open()
        assertTrue(camera.state.value.dialsDecide)
        for ((setting, label) in listOf(Setting.Mode to "A", Setting.Aperture to "f/4", Setting.Shutter to "1/60")) {
            assertEquals(setting, assertFailsWith<OnTheDial> { camera.choose(setting, label) }.setting)
        }
        camera.takeDials(true)
        assertTrue(camera.state.value.phoneHasDials)
        camera.choose(Setting.Aperture, "f/4")
        camera.choose(Setting.Mode, "A")
        camera.wait { !it.settings.getValue(Setting.Shutter).writable && it.settings.getValue(Setting.Aperture).writable && Setting.Compensation in it.settings }
        assertEquals(listOf("+5.0", "+4.7", "+4.3") + listOf("−4.7", "−5.0"), camera.labels(Setting.Compensation).run { take(3) + takeLast(2) })
        camera.choose(Setting.Compensation, "−0.3")
        assertEquals("f/4" to "−0.3", camera.state.value.run { label(Setting.Aperture) to label(Setting.Compensation) })
        camera.close()

        // The next one finds the camera as it was: the dials decide again, and the photos go to the same place
        val again = open(fakes.single())
        assertEquals(false, again.state.value.phoneHasDials)
        again.close()
    }

    @Test
    fun liveViewAndFocus() = runBlocking {
        val camera = open()
        camera.liveView(true)
        val frame = camera.picture()
        assertEquals(1024, width(frame.jpeg))
        assertEquals(FocusBox(0.5f, 0.5f, 0.1f, 1 / 12f), frame.boxes.single())
        assertEquals(false, frame.inFocus)
        val focus = async { camera.focusAt(0.25f, 0.75f) }
        val sharp = camera.picture { it.inFocus }.boxes.single()
        assertEquals(0.25f to 0.75f, sharp.x to sharp.y)
        focus.await()
        assertEquals(2, camera.wait { it.zooms > 0 }.zooms)
        camera.zoom(1)
        camera.picture { it.zoom == 6.1f && it.boxes.isEmpty() }
        camera.focusAt(1f, 0.5f)
        camera.zoom(2)
        camera.picture { it.zoom == 12.1f }
        camera.zoom(0)
        camera.picture { it.zoom == 1f }

        camera.choose(Setting.FocusArea, "Wide")
        camera.focusAt(0.5f, 0.25f) // a touch
        assertEquals(0.25f, camera.picture { it.boxes.single().x == 0.5f }.boxes.single().y)
        camera.liveView(false)
        withTimeout(5.seconds) { camera.frame.first { it == null } }
        camera.liveView(true)
        camera.picture()
        camera.close()
    }

    @Test
    fun photos() = runBlocking {
        val camera = open()
        camera.takePhoto(MutableStateFlow(false))
        assertEquals(1, camera.state.value.newFiles)
        camera.wait { it.shotsLeft == 1098 }
        delay(600)
        assertEquals(1, camera.state.value.newFiles, "the button is still down")
        assertEquals(listOf("DSC00418.JPG", "DSC00418.ARW"), camera.files().take(2).map { it.name })

        camera.choose(Setting.Release, "Continuous Hi")
        val held = MutableStateFlow(true)
        val photos = async { camera.takePhoto(held) }
        camera.wait { it.newFiles >= 5 }
        held.value = false
        photos.await()
        delay(600)
        val count = camera.state.value.newFiles
        delay(400)
        assertEquals(count, camera.state.value.newFiles, "the camera still takes photos")

        // Nothing to focus on at the left edge
        camera.focusAt(0f, 0.5f)
        assertEquals("The camera found no focus, so it took no photo", assertFailsWith<CameraMessage> { camera.takePhoto(MutableStateFlow(false)) }.message)
        camera.choose(Setting.FocusMode, "MF")
        camera.choose(Setting.Release, "Single")
        camera.takePhoto(MutableStateFlow(false))
        assertEquals(count + 1, camera.state.value.newFiles)
        camera.close()
    }

    /** The live picture of this one goes on meanwhile, so the seconds count from the button. */
    @Test
    fun theMeterAndALongExposure() = runBlocking {
        val camera = open()
        camera.liveView(true)
        assertEquals(0f, camera.wait { it.meter != null }.meter)
        camera.takeDials(true)
        camera.choose(Setting.Aperture, "f/4")
        assertEquals(0.97f, camera.wait { it.meter!! > 0 }.meter!!, 0.01f)
        camera.choose(Setting.Shutter, "4\"")
        val photo = async { camera.takePhoto(MutableStateFlow(false)) }
        val now = camera.wait { it.exposes != null }.exposes!!
        assertEquals(4.seconds, now.time)
        assertEquals(0.5f, now.left, 0.1f)
        photo.await()
        assertEquals(1, camera.state.value.newFiles)
        assertEquals(null, camera.state.value.exposes)
        camera.close()
    }

    /** A push of the button starts and ends a video on most cameras. On some, the button stays down. */
    @Test
    fun video() = runBlocking {
        for (options in listOf(arrayOf("--movie"), arrayOf("--movie", "--hold"))) {
            val camera = open(*options)
            assertTrue(camera.state.value.video)
            repeat(2) { round ->
                camera.record(true)
                delay(700)
                assertTrue(camera.state.value.recording)
                val before = camera.state.value.newFiles
                camera.record(false)
                camera.wait { !it.recording && it.newFiles == before + 1 }
                if (round == 1) assertEquals("MP4", camera.files().first().extension)
            }
            camera.close()
        }
        val camera = open()
        assertEquals("The camera did not start to record", assertFailsWith<CameraMessage> { camera.record(true) }.message)
        camera.close()
    }

    @Test
    fun files() = runBlocking {
        val camera = open()
        val files = camera.files()
        assertEquals(listOf("DSC00417.JPG", "DSC00416.JPG", "DSC00415.ARW", "DSC00414.JPG", "C0001.MP4", "DSC00412.JPG", "DSC00412.ARW", "DSC00411.HIF", "DSC00110.JPG"), files.map { it.name }.take(9))
        assertEquals(118, files.size, "more than one page of the list")
        assertEquals("20261229T162100", files.first().date)
        assertEquals(1, files.first().copies.size)
        assertEquals(listOf("DSC00414.JPG", "DSC00412.JPG", "DSC00412.ARW"), files.filter { camera.marked(it) }.map { it.name })
        val movie = files.first { it.video }
        var read = byteArrayOf()
        camera.read(movie) { part, _ -> read += part }
        assertEquals(camera.size(movie), read.size.toLong())
        assertContentEquals(ByteArray(3_072_000) { it.toByte() }, read.takeLast(3_072_000).toByteArray())
        assertEquals(160, width(camera.preview(movie, Detail.Small)!!.jpeg))
        assertNull(camera.preview(files.first { it.extension == "HIF" }, Detail.Small))
        previews(camera)

        // The camera cannot delete only the RAW of a photo
        val pair = files.filter { it.name.startsWith("DSC00412") }
        assertEquals("The camera deletes the RAW and the JPEG of a photo only together. Choose both", assertFailsWith<CameraMessage> { camera.delete(pair.take(1)) {} }.message)
        assertEquals(files, camera.files())
        val gone = mutableListOf<String>()
        camera.delete(pair + files.first()) { gone += it.name }
        assertEquals(listOf("DSC00412.JPG", "DSC00412.ARW", "DSC00417.JPG"), gone)
        assertEquals(files - pair.toSet() - files.first(), camera.files())
        camera.close()
    }

    private suspend fun previews(camera: Camera) {
        val files = camera.files()
        assertEquals(listOf(160, 1600, 1600), Detail.entries.map { width(camera.preview(files.first(), it)!!.jpeg) })
        assertEquals(listOf(160, 1616, 1616), Detail.entries.map { width(camera.preview(files.first { it.extension == "ARW" }, it)!!.jpeg) })
        val side = files.first { it.name == "DSC00416.JPG" }
        assertEquals(3, camera.preview(side, Detail.Small)?.turns)
        val sharp = FocusBox(0.25f, 0.25f, 500 / 7008f, 400 / 4672f)
        assertEquals(sharp, camera.focusOf(files.first()))
        assertEquals(sharp, camera.focusOf(files.first { it.extension == "ARW" }))
        assertEquals(FocusBox(sharp.y, 1 - sharp.x, sharp.height, sharp.width), camera.focusOf(side))
    }

    /** It shows its files only while its screen is locked, and changes the exposure only in steps. */
    @Test
    fun anOlderCamera() = runBlocking {
        val camera = open("--old")
        assertEquals("Sony ILCE-7M3", camera.name)
        assertEquals("1/125" to false, camera.state.value.settings.getValue(Setting.Shutter).run { current.label to writable })
        assertEquals(false, camera.state.value.dialsDecide)
        camera.choose(Setting.WhiteBalance, "Shade")
        camera.liveView(true)
        assertEquals(1024, width(camera.picture().jpeg))
        camera.takePhoto(MutableStateFlow(false))
        camera.wait { it.newFiles == 1 }

        // The files end the live picture, and it comes back after them
        val files = camera.files()
        assertEquals(listOf("DSC00418.JPG", "DSC00418.ARW", "DSC00417.JPG"), files.take(3).map { it.name })
        assertEquals(listOf("DSC00414.JPG", "DSC00412.JPG", "DSC00412.ARW"), files.filter { it.date >= "20261228T11" && !it.video && camera.marked(it) }.map { it.name })
        camera.delete(files.take(2)) {}
        previews(camera)
        assertEquals(160, width(camera.preview(files.first { it.video }, Detail.Small)!!.jpeg))
        assertNull(camera.frame.value)
        camera.picture()
        camera.choose(Setting.WhiteBalance, "Flash")
        camera.files()
        camera.choose(Setting.WhiteBalance, "Auto") // a change gives the screen back at once
        assertEquals("Auto", camera.state.value.label(Setting.WhiteBalance))
        camera.close()
    }
}
