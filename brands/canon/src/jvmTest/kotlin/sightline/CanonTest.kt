package sightline

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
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
import sightline.canon.Canon

/** The whole way over the network to tools/fake_eos.py, which does not share code with the app. */
class CanonTest {
    private val fakes = mutableListOf<Fake>()

    @AfterTest
    fun stop() = fakes.forEach { it.close() }

    private suspend fun open(vararg options: String): Camera {
        val fake = Fake(*options, model = "eos").also { fakes += it }
        return listOf(Canon).connect("127.0.0.1", fake.port, ByteArray(16) { it.toByte() })
    }

    private suspend fun Camera.wait(what: (CameraState) -> Boolean) = withTimeout(5.seconds) { state.first(what) }
    private suspend fun Camera.picture(what: (Frame) -> Boolean = { true }) = withTimeout(9.seconds) { frame.first { it != null && what(it) }!! }
    private fun Camera.labels(setting: Setting) = state.value.settings.getValue(setting).choices.map { it.label }
    private suspend fun Camera.choose(setting: Setting, label: String) = set(setting, state.value.settings.getValue(setting).choices.first { it.label == label })

    @Test
    fun settings() = runBlocking {
        val camera = open()
        assertEquals("Canon EOS R6m2", camera.name)
        assertEquals("1.5.0", camera.firmware)
        val shown = listOf(
            Setting.Mode to "M", Setting.Aperture to "f/5.6", Setting.Shutter to "1/125", Setting.Iso to "400", Setting.Compensation to "0.0", Setting.WhiteBalance to "Auto",
            Setting.FileType to "RAW + JPEG L", Setting.Look to "Standard", Setting.FocusMode to "One-Shot", Setting.FocusArea to "1 point",
            Setting.Subject to "People", Setting.Metering to "Evaluative", Setting.Release to "Single", Setting.ShutterType to "Electronic front curtain",
        )
        assertEquals(shown, shown.map { it.first to camera.state.value.label(it.first) })
        assertEquals(75, camera.state.value.battery)
        assertEquals(812, camera.state.value.shotsLeft)
        assertEquals("f/2.8 f/3.2 f/3.5 f/4 f/4.5 f/5 f/5.6 f/6.3 f/7.1 f/8 f/9 f/10 f/11 f/13 f/14 f/16 f/18 f/20 f/22", camera.labels(Setting.Aperture).joinToString(" "))
        assertEquals(listOf("30\"", "25\"", "20\"", "15\"") + listOf("1/4000", "1/5000", "1/6400", "1/8000"), camera.labels(Setting.Shutter).run { take(4) + takeLast(4) })
        assertEquals(listOf("Auto", "100", "125", "160", "200") + listOf("51200"), camera.labels(Setting.Iso).run { take(5) + last() })
        assertEquals(listOf("−3.0", "−2.7", "−2.3", "−2.0") + listOf("+2.7", "+3.0"), camera.labels(Setting.Compensation).run { take(4) + takeLast(2) })
        assertEquals(listOf("JPEG L", "RAW", "RAW + JPEG L", "cRAW"), camera.labels(Setting.FileType))

        for ((setting, label) in listOf(Setting.Aperture to "f/2.8", Setting.Compensation to "−0.3", Setting.FileType to "cRAW", Setting.Look to "Monochrome")) {
            camera.choose(setting, label)
            assertEquals(label, camera.state.value.label(setting))
        }
        // The camera has no list for the color temperature
        camera.choose(Setting.WhiteBalance, "Color temperature")
        camera.choose(Setting.Kelvin, "3200 K")
        assertEquals("3200 K", camera.state.value.label(Setting.Kelvin))
        // The camera decides about the shutter speed now
        camera.choose(Setting.Mode, "Av")
        camera.wait { !it.settings.getValue(Setting.Shutter).writable && it.settings.getValue(Setting.Aperture).writable }
        camera.close()
    }

    @Test
    fun liveViewAndFocus() = runBlocking {
        val camera = open()
        camera.liveView(true)
        val frame = camera.picture()
        assertEquals(960, javax.imageio.ImageIO.read(frame.jpeg.inputStream()).width)
        assertEquals(FocusBox(0.5f, 0.5f, 400 / 6000f, 300 / 4000f), frame.boxes.single())
        assertEquals(false, frame.inFocus)
        camera.focusAt(0.25f, 0.75f)
        val sharp = camera.picture { it.inFocus }.boxes.single()
        assertEquals(0.25f to 0.75f, sharp.x to sharp.y)

        camera.wait { it.zooms == 2 }
        camera.zoom(1)
        val near = camera.picture { it.zoom == 5f }.boxes.single()
        assertEquals(0.5f, near.x, 0.01f)
        assertEquals(400 * 5 / 6000f, near.width, 0.001f)
        // A tap at the right edge moves the focus by half of the part that is on the screen
        camera.focusAt(1f, 0.5f)
        camera.zoom(0)
        val moved = camera.picture { it.zoom == 1f && it.boxes.single().x > 0.3f }.boxes.single()
        assertEquals(0.35f, moved.x, 0.002f)
        assertEquals(0.75f, moved.y, 0.002f)
        camera.liveView(false)
        withTimeout(5.seconds) { camera.frame.first { it == null } }
        camera.liveView(true) // again, with the same steps before it
        camera.picture()
        camera.close()
    }

    @Test
    fun aCameraThatTakesOnlyTheWayOfAComputer() = runBlocking {
        val camera = open("--old")
        assertEquals("Canon EOS 6D Mark II", camera.name)
        camera.liveView(true)
        assertEquals(960, javax.imageio.ImageIO.read(camera.picture().jpeg.inputStream()).width)
        camera.takePhoto(MutableStateFlow(false))
        camera.wait { it.shotsLeft == 811 }
        assertEquals(listOf("JPG", "CR2"), camera.files().take(2).map { it.extension })
        camera.close()
    }

    @Test
    fun photos() = runBlocking {
        val camera = open()
        camera.takePhoto(MutableStateFlow(false))
        camera.wait { it.shotsLeft == 811 && it.newFiles == 4 } // a RAW and a JPEG on two cards
        delay(600)
        assertEquals(4, camera.state.value.newFiles, "the button is still down")

        camera.choose(Setting.Release, "Continuous H")
        assertTrue(camera.state.value.continuous)
        val held = MutableStateFlow(true)
        val photos = async { camera.takePhoto(held) }
        camera.wait { it.newFiles >= 4 + 12 }
        held.value = false
        photos.await()
        delay(600) // the last events
        val count = camera.state.value.newFiles
        delay(400)
        assertEquals(count, camera.state.value.newFiles, "the camera still takes photos")
        camera.close()
    }

    @Test
    fun theMeterAndALongExposure() = runBlocking {
        val camera = open()
        camera.liveView(true)
        assertEquals(0f, camera.wait { it.meter != null }.meter)
        camera.choose(Setting.Iso, "100")
        assertEquals(-2f, camera.wait { it.meter!! < -1 }.meter)
        camera.choose(Setting.Shutter, "1\"")
        assertEquals(3f, camera.wait { it.meter!! > 1 }.meter, "the scale ends here")
        val photo = async { camera.takePhoto(MutableStateFlow(false)) }
        assertEquals(1.seconds, camera.wait { it.exposes != null }.exposes!!.time)
        photo.await()
        assertEquals(null, camera.state.value.exposes)
        camera.wait { it.newFiles == 4 }
        camera.picture()
        camera.close()
    }

    @Test
    fun video() = runBlocking {
        val camera = open("--movie")
        assertTrue(camera.state.value.video)
        assertEquals("The camera records only while the live picture runs", assertFailsWith<CameraMessage> { camera.record(true) }.message)
        camera.liveView(true)
        camera.picture()
        camera.record(true)
        assertTrue(camera.state.value.recording)
        camera.record(false)
        camera.wait { !it.recording && it.newFiles == 1 }
        assertEquals("MP4", camera.files().first().extension)
        camera.close()
    }

    @Test
    fun theModeIsOnADial() = runBlocking {
        val camera = open("--dial")
        assertEquals(Setting.Mode, assertFailsWith<OnTheDial> { camera.choose(Setting.Mode, "Av") }.setting)
        camera.choose(Setting.Iso, "800") // the wheels leave the rest to both
        camera.takeDials(true)
        camera.choose(Setting.Mode, "Av")
        assertEquals("Av", camera.state.value.label(Setting.Mode))
        camera.close()
    }

    @Test
    fun files() = runBlocking {
        for ((raw, options) in listOf("CR3" to emptyArray(), "CR2" to arrayOf("--old"))) {
            val camera = open(*options)
            val files = camera.files()
            assertEquals(listOf("IMG_0417.JPG", "IMG_0416.JPG", "IMG_0415.$raw", "IMG_0414.JPG", "MVI_0413.MP4", "IMG_0412.$raw", "IMG_0412.JPG", "IMG_0411.HIF"), files.map { it.name })
            assertEquals("20261229T172100", files.first().date)
            assertEquals(1, files.first().copies.size)
            assertEquals(listOf("IMG_0414.JPG", "IMG_0412.$raw"), files.filter { camera.marked(it) }.map { it.name })
            val movie = files.first { it.video }
            var read = byteArrayOf()
            camera.read(movie) { part, _ -> read += part }
            assertEquals(camera.size(movie), read.size.toLong())
            assertContentEquals(ByteArray(3_072_000) { it.toByte() }, read.takeLast(3_072_000).toByteArray())

            suspend fun width(kind: String, detail: Detail) = camera.preview(files.first { it.extension == kind }, detail)?.let { javax.imageio.ImageIO.read(it.jpeg.inputStream()).width }
            assertEquals(listOf(160, 1600, 1600), Detail.entries.map { width("JPG", it) })
            assertEquals(listOf(160, 1600, 1600), Detail.entries.map { width(raw, it) })
            assertEquals(listOf(160, 160, 160), Detail.entries.map { width("MP4", it) })
            if (raw == "CR3") assertEquals(160, width("HIF", Detail.Small))

            // The camera stood on its side for one of them
            val side = files.first { it.name == "IMG_0416.JPG" }
            assertEquals(3, camera.preview(side, Detail.Small)?.turns)
            val sharp = FocusBox(1500 / 6000f, 1000 / 4000f, 400 / 6000f, 300 / 4000f)
            assertEquals(sharp, camera.focusOf(files.first()))
            assertEquals(sharp, camera.focusOf(files.first { it.extension == raw }))
            assertEquals(FocusBox(sharp.y, 1 - sharp.x, sharp.height, sharp.width), camera.focusOf(side))
            assertNull(camera.focusOf(movie))

            camera.delete(files.take(1)) {}
            assertEquals(files.drop(1), camera.files())
            assertNotNull(assertFailsWith<CameraMessage> { camera.delete(files.take(1)) {} }.message)
            camera.close()
        }
    }
}
