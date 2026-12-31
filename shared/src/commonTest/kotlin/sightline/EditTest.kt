package sightline

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import sightline.picture.Adjust
import sightline.picture.Cut
import sightline.picture.Edit
import sightline.picture.withFacts

class EditTest {
    /** The corners of the new photo, in the old one. */
    private fun Cut.corners() = listOf(-1, 1).flatMap { a -> listOf(-1, 1).map { b -> turnBack(Offset(a * width / 2, b * height / 2)) + Offset(x, y) } }

    @Test
    fun aPhotoWithoutChangesStaysWhole() {
        val cut = Edit().cut(6048, 4032)
        assertEquals(listOf(6048f, 4032f, 0f, 3024f, 2016f), listOf(cut.width, cut.height, cut.angle, cut.x, cut.y))
    }

    @Test
    fun aTurnToTheRightPutsTheLeftEdgeOnTop() {
        val cut = Edit(turns = 1).cut(600, 400)
        assertEquals(400f, cut.width, 0.1f)
        assertEquals(600f, cut.height, 0.1f)
        val top = cut.turnBack(Offset(0f, -cut.height / 2)) + Offset(cut.x, cut.y)
        assertEquals(0f, top.x, 0.1f)
        assertEquals(200f, top.y, 0.1f)
    }

    @Test
    fun theFrameNeverLeavesThePhoto() {
        val random = Random(1)
        repeat(2000) {
            var edit = Edit(mapOf(Adjust.Straighten to random.nextInt(-30, 31)), listOf(null, 1f, 0.8f, 16 / 9f, 9 / 16f).random(random), random.nextInt(4))
            repeat(3) { edit = edit.moved(Offset(random.nextFloat() * 4000 - 2000, random.nextFloat() * 4000 - 2000), 0.7f + random.nextFloat(), 6048, 4032) }
            val cut = edit.cut(6048, 4032)
            edit.ratio?.let { assertEquals(it, cut.width / cut.height, 0.001f) }
            assertTrue(cut.corners().all { it.x in -1f..6049f && it.y in -1f..4033f }, "$edit")
        }
    }

    @Test
    fun theFingerTakesThePhotoAlong() {
        val edit = Edit(turns = 1, zoom = 2f)
        val before = edit.cut(600, 400)
        val after = edit.moved(Offset(10f, 20f), 1f, 600, 400).cut(600, 400)
        // What was in the middle is now 10 to the right and 20 down
        val old = after.turnBack(Offset(10f, 20f)) + Offset(after.x, after.y)
        assertTrue(abs(old.x - before.x) < 0.1f && abs(old.y - before.y) < 0.1f)
    }

    /** Both orders of bytes. The turn is 6, and a second directory has a thumbnail. */
    @Test
    fun theFactsGoAlong() {
        for (order in listOf("49492a0008000000", "4d4d002a00000008")) {
            val little = order.startsWith("49")
            fun n(value: Int, bytes: Int) = (if (little) (0 until bytes) else (bytes - 1 downTo 0)).joinToString("") { (value shr 8 * it and 0xFF).toString(16).padStart(2, '0') }
            fun exif(turn: Int, next: Int) = order + n(2, 2) + n(0x010F, 2) + n(2, 2) + n(4, 4) + "4142430" + "0" + n(0x0112, 2) + n(3, 2) + n(1, 4) + n(turn, 2) + "0000" + n(next, 4)
            fun file(turn: Int, next: Int): String = exif(turn, next).let { "ffe1" + (it.length / 2 + 8).toString(16).padStart(4, '0') + "457869660000" + it }
            val old = "ffd8ffe000044a46" + file(6, 38) + "ffda0002aabbffd9"
            val new = withFacts("ffd8ffdb0002ffd9".hexToByteArray(), old.hexToByteArray())
            assertContentEquals(("ffd8" + file(1, 0) + "ffdb0002ffd9").hexToByteArray(), new)
        }
        val bare = "ffd8ffda0002ffd9".hexToByteArray()
        assertContentEquals(bare, withFacts(bare, bare))
    }
}
