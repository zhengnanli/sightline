package sightline.camera

/** Where a JPEG is inside of a file. */
internal class Piece(val at: Long, val size: Int)

/**
 * Finds the previews that a Nikon or a Canon puts into its photos and videos, the smallest first. The cameras give any
 * part of a file, and a few small parts are enough for this. The thumbnail is the first preview in all files, so
 * [firstOnly] saves most of the way.
 */
internal class Embedded(private val firstOnly: Boolean = false, private val part: suspend (at: Long, count: Int) -> ByteArray) {
    private var head = ByteArray(0)
    private val found = mutableListOf<Piece>()

    /** The quarter turns clockwise until the photo stands upright. The camera writes all pictures as it saw them. */
    var turns = 0
        private set
    private val enough get() = firstOnly && found.isNotEmpty()

    /** A CR3 has the notes of the maker in a box of its own. */
    private var notesOfCr3: Long? = null
    private val cr3 get() = text(head, 4, 8) == "ftypcrx "

    suspend fun previews(): List<Piece> {
        head = part(0, HEAD)
        when {
            head.size < 16 -> {}
            head[0] == 0xFF.toByte() -> jpeg()
            text(head, 0, 2) == "II" || text(head, 0, 2) == "MM" -> tiff(0)
            text(head, 4, 4) == "ftyp" -> boxes(0, Long.MAX_VALUE)
        }
        return found.filter { it.at > 0 && it.size > 0 }.sortedBy { it.size }
    }

    /**
     * The place of the focus, from the notes of the maker in the EXIF. The first cameras of the Z line and the Canons before 2007
     * have them in another order, and give null.
     */
    suspend fun focus(): FocusBox? {
        head = part(0, HEAD)
        if (head.size < 16) return null
        if (cr3) {
            boxes(0, Long.MAX_VALUE)
            return canonFocus(notesOfCr3 ?: return null, null)?.turned(turns)
        }
        val base = when {
            text(head, 6, 4) == "Exif" -> 12L
            text(head, 0, 2) == "II" || text(head, 0, 2) == "MM" -> 0L
            else -> return null
        }
        val exif = entry(base, null, 0x8769) ?: return null
        val notes = entry(base, exif, 0x927C) ?: return null
        val box = if (text(bytes(base + notes, 5), 0, 5) == "Nikon") nikonFocus(base + notes + 10) else canonFocus(base, notes)
        return box?.turned(turnsOf(entry(base, null, 0x0112)?.toInt()?.and(0xFFFF) ?: 1))
    }

    private suspend fun nikonFocus(notes: Long): FocusBox? {
        val info = bytes(notes + (entry(notes, null, 0xB7) ?: return null), 0x4A)
        if (info.size < 0x4A || text(info, 0, 2) != "04") return null
        val order = Order(info, text(bytes(notes, 2), 0, 2) == "II")
        val (width, height, x, y, boxWidth) = List(5) { order.u16(0x3E + 2 * it).toFloat() }
        if (width == 0f || height == 0f || x == 0f) return null
        return FocusBox(x / width, y / height, boxWidth / width, order.u16(0x48) / height)
    }

    /** All focus points with their sizes and places, which count from the middle and up, then a bit for each one in focus. The box holds these. */
    private suspend fun canonFocus(base: Long, notes: Long?): FocusBox? {
        val at = base + (entry(base, notes, 0x26) ?: entry(base, notes, 0x3C) ?: return null)
        val little = text(bytes(base, 2), 0, 2) == "II"
        val start = Order(bytes(at, 16), little)
        val points = start.u16(4)
        val (width, height) = listOf(start.u16(12).toFloat(), start.u16(14).toFloat())
        if (width == 0f || height == 0f) return null
        val all = Order(bytes(at + 16, 8 * points + 2 * ((points + 15) / 16)), little)
        val sharp = (0 until points).filter { all.u16(8 * points + 2 * (it / 16)) shr it % 16 and 1 == 1 && all.u16(2 * it) > 0 }
        if (sharp.isEmpty()) return null
        fun value(list: Int, point: Int) = all.u16(2 * (list * points + point)).toShort().toFloat()
        val left = sharp.minOf { value(2, it) - value(0, it) / 2 }
        val right = sharp.maxOf { value(2, it) + value(0, it) / 2 }
        val top = sharp.maxOf { value(3, it) + value(1, it) / 2 }
        val bottom = sharp.minOf { value(3, it) - value(1, it) / 2 }
        return FocusBox(0.5f + (left + right) / 2 / width, 0.5f - (top + bottom) / 2 / height, (right - left) / width, (top - bottom) / height)
    }

    private fun FocusBox.turned(turns: Int) = when (turns) {
        1 -> FocusBox(1 - y, x, height, width)
        2 -> FocusBox(1 - x, 1 - y, width, height)
        3 -> FocusBox(y, 1 - x, height, width)
        else -> this
    }

    /** The value of one entry in a directory. Null for the place of the directory means the first one. */
    private suspend fun entry(base: Long, directory: Long?, tag: Int): Long? {
        val start = bytes(base, 8)
        val little = text(start, 0, 2) == "II"
        val at = base + (directory ?: Order(start, little).u32(4))
        val count = Order(bytes(at, 2), little).u16(0)
        val list = Order(bytes(at + 2, 12 * count), little)
        return (0 until count).find { list.u16(12 * it) == tag }?.let { list.u32(12 * it + 8) }
    }

    private fun turnsOf(orientation: Int) = when (orientation) {
        3 -> 2
        6 -> 1
        8 -> 3
        else -> 0
    }

    /**
     * The stars of a photo, from the text (XMP). It comes first in the RAW of a Nikon, after the first segment of a JPEG, in an
     * entry of its own in a CR2, and in the box after the first ones in a CR3.
     */
    suspend fun stars(): Int {
        head = part(0, 2048)
        if (head.size < 16) return 0
        val near = when {
            head[0] == 0xFF.toByte() -> bytes(4L + big(head, 4, 2), 2048)
            cr3 -> bytes(24 + big(head, 24, 4), 2048)
            text(head, 8, 2) == "CR" -> entry(0, null, 0x02BC)?.let { bytes(it, 2048) } ?: return 0
            else -> head
        }
        return Regex("<xmp:Rating>(\\d)").find(text(near, 0, near.size))?.groupValues?.get(1)?.toInt() ?: 0
    }

    private suspend fun bytes(at: Long, count: Int) =
        if (at + count <= head.size) head.copyOfRange(at.toInt(), at.toInt() + count) else part(at, count)

    private suspend fun jpeg() {
        var at = 2L
        while (!enough) {
            val start = bytes(at, 12)
            if (start.size < 12 || start[0] != 0xFF.toByte()) return
            val size = big(start, 2, 2).toInt()
            when (start[1].toInt() and 0xFF) {
                0xE1 -> if (text(start, 4, 4) == "Exif") tiff(at + 10)
                0xE2 -> if (text(start, 4, 3) == "MPF") morePictures(at + 8, bytes(at + 8, size - 6))
                0xDA, 0xDB -> return // the picture itself
            }
            at += 2 + size
        }
    }

    /** The list of the previews behind the picture. The first one of the list is the picture itself. */
    private fun morePictures(base: Long, data: ByteArray) {
        val order = Order(data, text(data, 0, 2) == "II")
        val list = order.u32(4).toInt()
        for (entry in 0 until order.u16(list)) {
            val at = list + 2 + 12 * entry
            if (order.u16(at) != 0xB002) continue
            val pictures = order.u32(at + 8).toInt()
            for (one in 1 until (order.u32(at + 4) / 16).toInt()) {
                val here = pictures + 16 * one
                found += Piece(base + order.u32(here + 8), order.u32(here + 4).toInt())
            }
        }
    }

    /** The directories of a TIFF: the first ones, and those inside of them. A RAW is a TIFF, and so is the EXIF of a JPEG. */
    private suspend fun tiff(base: Long) {
        val start = bytes(base, 8)
        val little = text(start, 0, 2) == "II"
        val waiting = mutableListOf(Order(start, little).u32(4))
        var seen = 0
        while (waiting.isNotEmpty() && seen++ < 12 && !enough) {
            val at = base + waiting.removeAt(0)
            val list = Order(bytes(at, 2 + 12 * 32 + 4), little)
            val count = list.u16(0)
            var picture = 0L
            var strip = 0L
            var compressed = false
            for (entry in 0 until count) {
                val value = list.u32(12 * entry + 10)
                when (list.u16(12 * entry + 2)) {
                    0x0112 -> if (seen == 1) turns = turnsOf(list.u16(12 * entry + 10))
                    0x0103 -> compressed = list.u16(12 * entry + 10) == 6
                    0x0111 -> strip = base + value
                    0x0117 -> if (seen == 1 && compressed && !firstOnly) found += Piece(strip, value.toInt()) // the large JPEG of a CR2
                    0x0201 -> picture = base + value
                    0x0202 -> found += Piece(picture, value.toInt())
                    0x014A -> {
                        val inside = list.u32(12 * entry + 6).toInt()
                        if (inside == 1) waiting += value
                        else Order(bytes(base + value, 4 * inside), little).let { all -> repeat(inside) { waiting += all.u32(4 * it) } }
                    }
                }
            }
            list.u32(12 * count + 2).takeIf { it > 0 }?.let { waiting += it }
        }
    }

    /**
     * The boxes of a video, and of a CR3, which has the same form. Nikon has a thumbnail (NCTH) and a preview (NCVW) in a box of its
     * own. Canon has the thumbnail in a box for its facts. In a CR3, a preview and all data of the picture come after that.
     */
    private suspend fun boxes(from: Long, to: Long) {
        var at = from
        var size = 0L // of the first sample of a track
        repeat(64) {
            if (at + 8 > to || enough) return
            val start = bytes(at, 32)
            if (start.size < 16) return
            val long = big(start, 0, 4) == 1L
            val end = at + if (long) big(start, 8, 8) else big(start, 0, 4)
            val inside = at + if (long) 16 else 8
            when (text(start, 4, 4)) {
                "moov" -> {
                    boxes(inside, end)
                    if (!cr3) return
                }
                "udta", "NCDT" -> return boxes(inside, end)
                "NCTH", "NCVW" -> found += Piece(inside, (end - inside).toInt())
                "uuid" -> when (big(start, 8, 4)) {
                    0x85C0B687 -> boxes(inside + 16, end)
                    0xEAF42B5E -> boxes(inside + 24, end)
                }
                "CNTH" -> boxes(inside, end)
                "THMB", "PRVW", "CNDA" -> jpegIn(inside, end)
                "CMT1" -> turns = turnsOf(entry(inside, null, 0x0112)?.toInt()?.and(0xFFFF) ?: 1)
                "CMT3" -> notesOfCr3 = inside
                "trak", "mdia", "minf", "stbl" -> if (cr3) boxes(inside, end)
                "stsz" -> size = big(start, 12, 4).takeIf { it > 0 } ?: big(start, 20, 4)
                "co64" -> jpegIn(big(start, 16, 8), big(start, 16, 8) + size)
                "mdat" -> if (cr3) return
            }
            if (end < at + 8) return
            at = end
        }
    }

    /** A JPEG that starts a few bytes into a box. */
    private suspend fun jpegIn(from: Long, to: Long) {
        val start = bytes(from, 64)
        val skip = text(start, 0, start.size).indexOf(JPEG)
        if (skip >= 0) found += Piece(from + skip, (to - from - skip).toInt())
    }

    private class Order(private val data: ByteArray, private val little: Boolean) {
        fun u16(at: Int) = if (little) byte(at) or (byte(at + 1) shl 8) else (byte(at) shl 8) or byte(at + 1)
        fun u32(at: Int) = if (little) u16(at).toLong() or (u16(at + 2).toLong() shl 16) else (u16(at).toLong() shl 16) or u16(at + 2).toLong()
        private fun byte(at: Int) = data[at].toInt() and 0xFF
    }

    private fun big(data: ByteArray, at: Int, count: Int) = (at until at + count).fold(0L) { sum, i -> (sum shl 8) or (data[i].toLong() and 0xFF) }
    private fun text(data: ByteArray, at: Int, count: Int) = CharArray(count) { (data[at + it].toInt() and 0xFF).toChar() }.concatToString()

    private companion object {
        /** The EXIF of a JPEG of the Z f fills 64 KB, with the thumbnail in it. */
        const val HEAD = 1 shl 16
        const val JPEG = "\u00FF\u00D8\u00FF"
    }
}
