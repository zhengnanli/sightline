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
import kotlin.time.TimeSource
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import sightline.camera.Camera
import sightline.camera.CameraMessage
import sightline.camera.CameraState
import sightline.camera.Curve
import sightline.camera.Detail
import sightline.camera.FocusBox
import sightline.camera.MustPair
import sightline.camera.OnTheDial
import sightline.camera.Setting
import sightline.camera.connect
import sightline.nikon.Nikon
import sightline.ptp.PtpIp

/** The whole way over the network to tools/fake_zf.py, which does not share code with the app. */
class NikonTest {
    private val fakes = mutableListOf<Fake>()
    private fun fake(vararg options: String) = Fake(*options).also { fakes += it }.port

    @AfterTest
    fun stop() = fakes.forEach { it.close() }

    private val phone = ByteArray(16) { it.toByte() }
    private suspend fun open(port: Int) = listOf(Nikon).connect("127.0.0.1", port, phone)
    private suspend fun Camera.wait(what: (CameraState) -> Boolean) = withTimeout(5.seconds) { state.first(what) }
    private suspend fun Camera.choose(setting: Setting, label: String) =
        set(setting, state.value.settings.getValue(setting).choices.first { it.label == label })

    @Test
    fun aRecipeGoesIntoASlotAndComesBackOut() = runBlocking<Unit> {
        val camera = open(fake("--photo"))
        val before = camera.state.value.recipes
        assertEquals(listOf("Velvet", "Soft Portrait", "Dark Mono") + List(6) { null }, before.map { it?.name })
        assertEquals("Vivid  ·  Sharpening +4  ·  Mid-range +2  ·  Clarity +1  ·  Saturation +1  ·  Own curve", before[0]!!.about)
        assertTrue("Velvet" in camera.state.value.settings.getValue(Setting.Look).choices.map { it.label })

        // An empty slot, one in use, and back
        camera.recipes!!.put(4, before[0]!!)
        assertEquals(before[0], camera.state.value.recipes[4])
        camera.recipes!!.use(4)
        assertEquals(4, camera.state.value.recipeInUse)
        assertEquals("Velvet", camera.state.value.label(Setting.Look))
        camera.recipes!!.put(0, before[1]!!)
        assertEquals("Soft Portrait", camera.state.value.recipes[0]?.name)
        camera.recipes!!.put(0, before[0]!!)
        assertEquals(before.take(4), camera.state.value.recipes.take(4))
        assertFailsWith<CameraMessage> { camera.recipes!!.use(5) } // it is empty

        // The camera does not let go of the one in use, so it takes another look first
        camera.recipes!!.remove(1)
        assertEquals(listOf("Velvet", null, "Dark Mono", null, "Velvet"), camera.state.value.recipes.take(5).map { it?.name })
        assertEquals(4, camera.state.value.recipeInUse)
        camera.recipes!!.remove(4)
        assertEquals(null, camera.state.value.recipes[4])
        assertEquals("Standard", camera.state.value.label(Setting.Look))
    }

    @Test
    fun aCameraCanKeepItsRecipes() = runBlocking<Unit> {
        val camera = open(fake("--photo", "--keeps"))
        val before = camera.state.value.recipes
        assertFailsWith<CameraMessage> { camera.recipes!!.remove(0) }
        assertEquals(before, camera.state.value.recipes)
    }

    @Test
    fun theLivePictureGoesCloserToTheFocus() = runBlocking<Unit> {
        val camera = open(fake())
        camera.liveView(true)
        val whole = withTimeout(5.seconds) { camera.frame.first { it != null }!! }
        assertEquals(3, camera.state.value.zooms)
        assertEquals(1f, whole.zoom)
        camera.focusAt(0.25f, 0.75f)
        camera.zoom(2)
        assertEquals(6048 / 1024f, withTimeout(5.seconds) { camera.frame.first { it != null && it.zoom > 1 }!! }.zoom)
        // A tap at the right edge moves the focus by half of the part that is on the screen
        camera.focusAt(1f, 0.5f)
        camera.zoom(0)
        val box = withTimeout(5.seconds) { camera.frame.first { it?.zoom == 1f && it.boxes.single().x > 0.3f }!! }.boxes.single()
        assertEquals(0.25f + 512 / 6048f, box.x, 0.001f)
        assertEquals(0.75f, box.y, 0.001f)
        // The camera records no magnified picture, so the app shows all of it first
        camera.zoom(1)
        camera.record(true)
        assertEquals(0, camera.state.value.zoom)
        camera.close()
    }

    @Test
    fun quickSettingsOfAPictureControl() = runBlocking<Unit> {
        val camera = open(fake("--photo"))
        val now = { camera.state.value.tuning.mapValues { it.value.current.label } }
        suspend fun tune(name: String, label: String) = camera.recipes!!.tune(name, camera.state.value.tuning.getValue(name).choices.first { it.label == label })
        val standard = mapOf("Sharpening" to "+3", "Mid-range" to "+2", "Clarity" to "+1", "Contrast" to "0", "Brightness" to "0", "Saturation" to "0", "Hue" to "0")
        assertEquals(standard, now())
        tune("Saturation", "+1.5")
        tune("Contrast", "Auto")
        assertEquals(standard + mapOf("Saturation" to "+1.5", "Contrast" to "Auto"), now())
        assertTrue(camera.state.value.tuned)
        camera.recipes!!.tune("", null)
        assertEquals(standard, now())
        assertTrue(!camera.state.value.tuned)

        // A tone curve has the say over contrast, and black and white has filters
        camera.recipes!!.use(2)
        assertEquals(setOf("Sharpening", "Mid-range", "Clarity", "Filter", "Toning"), now().keys)
        tune("Filter", "Red")
        assertEquals("Red", now()["Filter"])
    }

    /** The switch of the camera for it is the first value of the ISO. */
    @Test
    fun theCameraOrTheUserChoosesTheIso() = runBlocking<Unit> {
        val camera = open(fake("--photo"))
        camera.takeDials(true)
        camera.liveView(true)
        assertEquals(listOf("Auto", "100", "125"), camera.state.value.settings.getValue(Setting.Iso).choices.take(3).map { it.label })
        assertEquals("400", camera.state.value.label(Setting.Iso))
        camera.choose(Setting.Iso, "Auto")
        assertEquals("Auto", camera.state.value.label(Setting.Iso))
        camera.choose(Setting.Shutter, "1/1000")
        assertEquals(0f, camera.wait { it.isoNow == 1600 }.meter!!, 0.2f)
        camera.choose(Setting.Iso, "200")
        assertEquals("200", camera.state.value.label(Setting.Iso))
        assertEquals(-3f, camera.wait { it.meter!! < -1 }.meter)
        assertEquals(null, camera.wait { it.isoNow == null }.isoNow)
        camera.choose(Setting.Shutter, "1/30")
        assertEquals(2f, camera.wait { it.meter!! > 1 }.meter!!, 0.2f)
        camera.choose(Setting.Iso, "Auto")
        assertEquals("Auto", camera.state.value.label(Setting.Iso))
        camera.liveView(false)
        camera.wait { it.meter == null && it.isoNow == null }
        camera.close()
    }

    /** The screen counts the seconds from when the camera began, and not from the tap. */
    @Test
    fun aLongExposure() = runBlocking<Unit> {
        val camera = open(fake("--photo"))
        camera.takeDials(true)
        camera.choose(Setting.Shutter, "2\"")
        camera.liveView(true)
        withTimeout(5.seconds) { camera.frame.first { it != null } }
        val tap = TimeSource.Monotonic.markNow()
        val photo = async { camera.takePhoto(MutableStateFlow(false)) }
        val now = camera.wait { it.exposes != null }.exposes!!
        assertEquals(2.seconds, now.time)
        val focus = (tap.elapsedNow() - now.start.elapsedNow()).inWholeMilliseconds
        assertTrue(focus in 300..700, "the exposure began after $focus ms, and the software camera focuses for 500")
        photo.await()
        camera.wait { it.newFiles == 2 } // one on each card
        assertTrue(tap.elapsedNow() in 2.4.seconds..3.5.seconds, "it took ${tap.elapsedNow()}")
        assertEquals(null, camera.state.value.exposes)
        assertEquals(null, camera.state.value.lost)
        camera.choose(Setting.Shutter, "1/250")
        camera.takePhoto(MutableStateFlow(false))
        assertEquals(null, camera.state.value.exposes)
        camera.close()
    }

    @Test
    fun videoSettings() = runBlocking {
        val camera = open(fake())
        assertEquals("Nikon Z f", camera.name)
        val state = camera.state.value
        assertTrue(state.video)
        val shown = listOf(
            Setting.Mode to "M", Setting.Aperture to "f/4", Setting.Shutter to "1/60", Setting.Iso to "1600",
            Setting.Compensation to "0.0", Setting.WhiteBalance to "Color temperature", Setting.Kelvin to "5260 K",
            Setting.FileType to "H.265 10-bit MOV", Setting.FrameSize to "3840×2160 60p", Setting.Tone to "N-Log",
            Setting.FocusMode to "AF-F", Setting.Subject to "People", Setting.Stabilizer to "Sport",
        )
        assertEquals(shown, shown.map { it.first to state.label(it.first) })
        assertEquals(Curve.NLog, state.curve)
        assertEquals(80, state.battery)

        camera.choose(Setting.Aperture, "f/2.8")
        assertEquals("f/2.8", camera.state.value.label(Setting.Aperture))
        camera.choose(Setting.FrameSize, "1920×1080 120p")
        assertEquals("1920×1080 120p", camera.state.value.label(Setting.FrameSize))
        camera.choose(Setting.Tone, "SDR") // a property with a code of four bytes
        assertEquals(Curve.Rec709, camera.state.value.curve)
        camera.choose(Setting.FileType, "H.264 8-bit MP4")
        assertNull(camera.state.value.label(Setting.Tone), "H.264 has no tone")
        camera.close()
    }

    @Test
    fun dialsDecideUntilThePhoneTakesThem() = runBlocking {
        val camera = open(fake())
        assertEquals(Setting.Shutter, assertFailsWith<OnTheDial> { camera.choose(Setting.Shutter, "1/125") }.setting)
        assertEquals("1/60", camera.state.value.label(Setting.Shutter))
        camera.takeDials(true)
        camera.choose(Setting.Shutter, "1/125")
        assertEquals("1/125", camera.state.value.label(Setting.Shutter))
        camera.close()
    }

    @Test
    fun liveViewAndVideo() = runBlocking {
        val camera = open(fake())
        camera.liveView(true)
        val frame = withTimeout(5.seconds) { camera.frame.first { it != null } }!!
        val picture = javax.imageio.ImageIO.read(frame.jpeg.inputStream())
        assertEquals(1024 to 576, picture.width to picture.height)
        assertTrue(assertNotNull(frame.roll) in -2f..2f)
        assertEquals(4, assertNotNull(frame.sound).size)
        assertEquals(0.5f, frame.boxes.single().x, 0.001f)

        camera.focusAt(0.25f, 0.75f)
        val moved = withTimeout(5.seconds) { camera.frame.first { it!!.boxes.single().x < 0.3f } }!!
        assertEquals(0.75f, moved.boxes.single().y, 0.001f)

        camera.record(true)
        assertEquals(2700, withTimeout(5.seconds) { camera.frame.first { it!!.recordLeft != null } }!!.recordLeft)
        assertTrue(camera.state.value.recording)
        val before = camera.state.value.newFiles
        camera.record(false)
        camera.wait { !it.recording && it.newFiles == before + 1 }

        camera.liveView(false)
        withTimeout(5.seconds) { camera.frame.first { it == null } }
        camera.close()
    }

    @Test
    fun photo() = runBlocking {
        val camera = open(fake("--photo"))
        val state = camera.state.value
        assertEquals("RAW + JPEG Fine", state.label(Setting.FileType))
        assertEquals("Size L", state.label(Setting.FrameSize))
        assertEquals("+0.3", state.label(Setting.Compensation))
        assertNull(state.label(Setting.Microphone))
        val refused = assertFailsWith<CameraMessage> { camera.record(true) }
        assertEquals("Turn the photo/video selector of the camera to video", refused.message)
        camera.takePhoto(MutableStateFlow(false))
        camera.wait { it.shotsLeft == state.shotsLeft!! - 1 }
        camera.close()
    }

    @Test
    fun files() = runBlocking {
        val camera = open(fake())
        val files = camera.files()
        assertEquals(10, files.size, "each photo is on two cards, and once in the list")
        assertEquals("DSC_0420.JPG", files.first().name)
        assertEquals("20261230T192100", files.first().date)
        assertEquals(listOf("DSC_0417.JPG", "DSC_0414.JPG"), files.filter { camera.marked(it) }.map { it.name })
        val movie = files.first { it.video }
        var read = byteArrayOf()
        camera.read(movie) { part, _ -> read += part }
        assertEquals(camera.size(movie), read.size.toLong())
        assertContentEquals(ByteArray(3_072_000) { it.toByte() }, read.takeLast(3_072_000).toByteArray())
        for (kind in listOf("JPG", "NEF", "MOV")) for ((detail, width) in listOf(Detail.Small to 160, Detail.Screen to 1024, Detail.Full to if (kind == "JPG") 1600 else 1024)) {
            val preview = assertNotNull(camera.preview(files.first { it.extension == kind }, detail), "$kind has no preview")
            assertEquals(width, javax.imageio.ImageIO.read(preview.jpeg.inputStream()).width, kind)
            assertEquals(0, preview.turns)
        }
        // The camera stood on its side for one of them
        val (upright, side) = listOf("DSC_0420.JPG", "DSC_0419.JPG").map { name -> files.first { it.name == name } }
        assertEquals(3, camera.preview(side, Detail.Small)?.turns)
        assertEquals(FocusBox(1210 / 6048f, 2040 / 3400f, 300 / 6048f, 298 / 3400f), camera.focusOf(upright))
        assertEquals(FocusBox(2040 / 3400f, 1 - 1210 / 6048f, 298 / 3400f, 300 / 6048f), camera.focusOf(side))
        assertNull(camera.focusOf(movie))
        camera.close()
    }

    @Test
    fun aDeletedPhotoIsGoneFromBothCards() = runBlocking {
        val camera = open(fake())
        val before = camera.files()
        val photo = before.first { it.name == "DSC_0420.JPG" }
        assertEquals(1, photo.copies.size)
        camera.delete(listOf(photo)) {}
        assertEquals(before - photo, camera.files())
        assertFailsWith<CameraMessage> { camera.delete(listOf(photo)) {} }
        camera.close()
    }

    @Test
    fun aRestingCameraIsLeftAlone() = runBlocking {
        val camera = open(fake("--photo"))
        val held = MutableStateFlow(false)
        camera.rest(true)
        delay(600)
        camera.takePhoto(held)
        delay(800)
        assertEquals(0, camera.state.value.newFiles, "the app asked for news")
        camera.rest(false)
        camera.wait { it.newFiles > 0 } // one for each card
        camera.close()
    }

    @Test
    fun aSeriesLastsAsLongAsTheButtonIsDown() = runBlocking {
        val camera = open(fake("--photo"))
        camera.choose(Setting.Release, "Continuous H")
        val held = MutableStateFlow(true)
        val photos = async { camera.takePhoto(held) }
        camera.wait { it.newFiles >= 8 } // four photos on two cards
        held.value = false
        photos.await()
        delay(400) // the last events
        val count = camera.state.value.newFiles
        delay(400)
        assertEquals(count, camera.state.value.newFiles, "the camera still takes photos")

        camera.choose(Setting.Release, "Single")
        camera.takePhoto(held)
        delay(400)
        assertEquals(count + 2, camera.state.value.newFiles)
        camera.close()
    }

    @Test
    fun shutterType() = runBlocking {
        val camera = open(fake("--photo"))
        assertEquals("Auto", camera.state.value.label(Setting.ShutterType))
        for (type in listOf("Electronic (silent)", "Mechanical", "Electronic front curtain", "Electronic (silent)", "Auto")) {
            camera.choose(Setting.ShutterType, type)
            assertEquals(type, camera.state.value.label(Setting.ShutterType))
        }
        camera.close()
    }

    @Test
    fun pairing() = runBlocking {
        val port = fake("--pair")
        val question = assertFailsWith<MustPair> { open(port) }
        assertEquals("Nikon Z f" to "4711", question.camera to question.code)
        question.answer(true)
        val camera = open(port)
        assertEquals("f/4", camera.state.value.label(Setting.Aperture))
        camera.close()
    }

    @Test
    fun aLostLinkIsNoticed() = runBlocking {
        val camera = open(fake())
        camera.liveView(true)
        withTimeout(5.seconds) { camera.frame.first { it != null } }
        fakes.single().close()
        assertNotNull(camera.wait { it.lost != null }.lost)
        assertEquals(false, PtpIp.listens("127.0.0.1", 1))
    }
}
