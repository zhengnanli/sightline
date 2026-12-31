package sightline

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest
import sightline.camera.CameraMessage
import sightline.nikon.PictureControl

class PictureControlTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun record(kind: Int, data: ByteArray) = bytes(0, 0, kind shr 8, kind and 0xFF, 0, 0, data.size shr 8, data.size and 0xFF) + data
    private fun file(vararg records: ByteArray) = "NCP\u0000".encodeToByteArray() + records.fold(ByteArray(0)) { all, one -> all + one } + ByteArray(4)
    private fun name(text: String) = text.encodeToByteArray().copyOf(20)

    /** The Neutral of a Z f. */
    private val factory: suspend (Int) -> ByteArray = { bytes(it, 0) + name("NEUTRAL") + bytes(0, 1, 0, 8, 4, 2) + ByteArray(8) }

    @Test
    fun newFile() = runTest {
        val np3 = file(
            record(0x100, "0300".encodeToByteArray()), record(0x200, name("Autumn")), record(0x300, bytes(0x03, 0xC2)),
            record(0x600, bytes(0x8B, 4)), record(0x700, bytes(0x00, 4)), record(0x800, bytes(0x84, 4)), record(0x900, bytes(0xFF, 4)),
            record(0xA00, bytes(0x86, 4)), record(0xB00, bytes(0x74, 4)), record(0xC00, bytes(0xFF, 0)), record(0x1600, bytes(0x82, 4)),
        )
        val data = PictureControl.fromFile(np3, factory)
        assertContentEquals(bytes(2, 0) + name("Autumn") + bytes(0, 0, 0, 11, 2, -128, 4, 0, 6, -12, 0, 0, 0, 0), data)
        assertEquals("Neutral  ·  Sharpening +2.75  ·  Mid-range +0.5  ·  Clarity auto  ·  Contrast +1  ·  Saturation +1.5  ·  Hue −3", PictureControl.recipe(data)!!.about)
    }

    @Test
    fun oldFileWithACurve() = runTest {
        val curve = ByteArray(578) { it.toByte() }
        val body = "0100".encodeToByteArray() + name("Old Film") + bytes(0x03, 0xC2, 0, 0, 0x85, 0x01, 0x01, 0x81, 0x7F, 0xFF, 0xFF, 0xFF)
        val data = PictureControl.fromFile(file(record(1, body), record(2, curve)), factory)
        assertContentEquals(bytes(2, 0) + name("Old Film") + bytes(0, 0, 0, 20, 4, 0, 0, 0, 4, -4, 0, 0, 0, 1) + curve, data)
    }

    /** What the camera sent goes into a file, and comes back the same from it. */
    @Test
    fun thereAndBack() = runTest {
        val color = bytes(2, 0) + name("Autumn") + bytes(0, 0, 0, 11, -2, -128, 4, 1, 6, -12, 0, 0, 0, 0)
        val mono = bytes(4, 0) + name("Sepia") + bytes(0, 0, 0, 12, 8, 0, -4, 0, 0, 0, 2, 1, 12, 0)
        val curve = bytes(3, 0) + name("Slide") + bytes(0, 0, 0, 16, 8, 0, 0, 0, 4, -4, 0, 0, 0, 1) + ByteArray(578) { it.toByte() }
        for (data in listOf(color, mono, curve)) assertContentEquals(data, PictureControl.fromFile(PictureControl.toFile(data)) { PictureControl.plain(it) })
    }

    @Test
    fun whatTheCameraCannotUse() = runTest {
        suspend fun fails(file: ByteArray, why: String) = assertFailsWith<CameraMessage> { PictureControl.fromFile(file, factory) }.let { assertEquals(true, why in it.message!!, it.message) }
        fails(file(record(0x200, name("Teal")), record(0x300, bytes(0, 0x20))), "Flexible Color")
        fails(file(record(0x200, name("Odd")), record(0x300, bytes(0x77, 0x77))), "base")
        fails("a text file with some words".encodeToByteArray(), "not a Picture Control")
        fails(file(record(0x200, name("Cut"))).copyOf(30), "damaged")
        assertEquals(null, PictureControl.recipe(ByteArray(36)))
    }
}
