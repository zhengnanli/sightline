package sightline

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import sightline.camera.CameraMessage
import sightline.picture.Lut

class PictureTest {
    @Test
    fun nLogGoesBothWays() {
        for (light in listOf(0f, 0.01f, 0.18f, 0.327f, 0.329f, 1f, 10f)) {
            val back = Lut.nLogLight(Lut.nLogSignal(light))
            assertTrue(abs(back - light) <= 0.0005f + light / 1000, "$light came back as $back")
        }
        assertEquals(372f, Lut.nLogSignal(0.18f) * 1023, 1f) // gray in Nikon's specification
    }

    @Test
    fun theLutOfTheAppKeepsGrayGray() {
        val lut = Lut.nLogToRec709
        for (step in 0 until lut.size) {
            val at = 3 * (step + lut.size * step + lut.size * lut.size * step)
            assertEquals(lut.colors[at], lut.colors[at + 1], 0.002f)
            assertEquals(lut.colors[at], lut.colors[at + 2], 0.002f)
        }
    }

    @Test
    fun readsACube() {
        val text = """
            TITLE "Swap red and blue"
            # a comment
            LUT_3D_SIZE 2
            DOMAIN_MIN 0.0 0.0 0.0
            DOMAIN_MAX 1.0 1.0 1.0

            0 0 0
            0 0 1
            0 1 0
            0 1 1
            1 0 0
            1 0 1
            1 1 0
            1 1 1
        """.trimIndent()
        val lut = Lut.parse(text)
        assertEquals(2, lut.size)
        // First row: green is 0. Red changes first, then blue in the next square
        assertContentEquals(intArrayOf(0xFF000000.toInt(), 0xFF0000FF.toInt(), 0xFFFF0000.toInt(), 0xFFFF00FF.toInt()), lut.strip().copyOf(4))
        assertFailsWith<CameraMessage> { Lut.parse("LUT_1D_SIZE 2\n0 0 0\n1 1 1") }
        assertFailsWith<CameraMessage> { Lut.parse(text.removeSuffix("1 1 1")) }
    }
}
