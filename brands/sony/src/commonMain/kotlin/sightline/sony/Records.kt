package sightline.sony

import sightline.camera.FocusBox
import sightline.camera.Frame
import sightline.ptp.PropDesc
import sightline.ptp.Reader
import sightline.ptp.Value
import sightline.ptp.ValueType
import sightline.ptp.ptpTime

/**
 * A property as the camera describes it. [offered] are the values that it takes now. [known] are all that it can have, on newer cameras:
 * while a dial decides, [offered] is empty.
 */
internal class Description(val type: ValueType, val isOff: Boolean, val now: Value, val offered: List<Value>, val known: List<Value>) {
    companion object {
        /** All in one answer. A form that the app does not know ends the list, because its length is unknown, too. */
        fun list(data: ByteArray): Map<Int, Description> = buildMap {
            if (data.size < 8) return@buildMap
            val reader = Reader(data, 8)
            try {
                while (reader.left > 6) read(reader)?.let { (code, description) -> put(code, description) }
            } catch (_: IndexOutOfBoundsException) {
            } catch (_: IllegalArgumentException) {
            }
        }

        private fun read(from: Reader): Pair<Int, Description>? = with(from) {
            val code = u16()
            val kind = u16()
            skip(1) // whether it can change at all
            val on = u8()
            if (kind != TEXT && kind and ARRAY != 0) {
                val type = ValueType(kind and ARRAY.inv())
                repeat(2) { repeat(u32().toInt()) { type.read(this) } }
                u8()
                return null
            }
            val type = ValueType(kind)
            type.read(this) // the value of the factory
            val now = type.read(this)
            var offered = emptyList<Value>()
            var known = offered
            when (u8()) {
                1 -> offered = PropDesc.range(type.read(this), type.read(this), type.read(this))
                2 -> {
                    offered = List(u16()) { type.read(this) }
                    // Older cameras have no second list. Then the code of the next property is here, and all of them are larger
                    known = if (left >= 2 && Reader(bytes, at).u16() < 0x200) List(u16()) { type.read(this) } else offered
                }
            }
            return code to Description(type, on == 0, now, offered, known)
        }

        private const val TEXT = 0xFFFF
        private const val ARRAY = 0x4000
    }
}

/** A live picture: the places of a JPEG and of the facts about it. With a [ratio] over 1, it is a part of the whole. */
internal class LiveImage(private val data: ByteArray, private val ratio: Float) {
    private val places = if (data.size < 16) List(4) { 0 } else Reader(data).run { List(4) { u32().toInt() } }
    val ready get() = places[1] > 2 && places[0] >= 16 && places[0] + places[1].toLong() <= data.size

    fun frame(): Frame {
        val (boxes, sharp) = if (ratio > 1) emptyList<FocusBox>() to false else try { focus() } catch (_: IndexOutOfBoundsException) { emptyList<FocusBox>() to false }
        return Frame(data.copyOfRange(places[0], places[0] + places[1]), boxes, sharp, zoom = ratio)
    }

    /** After a block that nobody knows comes the one with the focus. Each has the size of its grid, a count, and 24 bytes for each box. */
    private fun focus(): Pair<List<FocusBox>, Boolean> {
        val facts = Reader(data, places[2])
        if (places[3] < 0x48 || facts.u16() <= 0x27) return emptyList<FocusBox>() to false
        facts.at = places[2] + 0x28
        facts.skip(8)
        facts.skip(6 + 24 * facts.u16())
        val width = facts.u32().toFloat()
        val height = facts.u32().toFloat()
        val count = facts.u16()
        facts.skip(6)
        var sharp = false
        val boxes = List(minOf(count, 64)) {
            facts.skip(2)
            if (facts.u16() == 2) sharp = true
            facts.skip(4)
            val (x, y, high, wide) = List(4) { facts.u32().toFloat() }
            FocusBox(x / width, y / height, wide / width, high / height)
        }
        return (if (width > 0 && height > 0) boxes else emptyList()) to sharp
    }
}

/** A photo or a video on a card. A RAW and a JPEG of one photo are two files in it. */
internal class Content(val number: Long, val created: Long, val date: String, val rating: Int, val files: List<File>) {
    class File(val number: Int, val path: String, val size: Long)

    companion object {
        /** The answer has 144 bytes before the count. */
        fun list(data: ByteArray): List<Content> {
            if (data.size < 0x94) return emptyList()
            val reader = Reader(data, 0x90)
            return List(reader.u32().toInt()) { read(reader) }
        }

        private fun read(from: Reader): Content = with(from) {
            skip(4)
            val number = u32()
            skip(4 * 5) // folder, number of the photo, group, and whether it stands for the group
            val utc = u64()
            skip(8)
            val local = u64()
            skip(8)
            val rating = u32().toInt()
            skip(8)
            skip(u32().toInt()) // shot marks
            val files = List(u32().toInt()) {
                val file = u16()
                skip(2)
                val path = List(u32().toInt()) { u8().toChar() }.filter { it != '\u0000' }.joinToString("")
                skip(4)
                val size = u64()
                skip(32)
                for (words in listOf(2, 19, 4)) if (u32() != 0L) skip(4 * words) // facts about the picture, the video and the sound
                File(file, path, size)
            }
            return Content(number, utc, ptpTime(local / 1000), rating, files)
        }
    }
}
