package sightline.camera

/** Where a JPEG is inside of a file. */
class Piece(val at: Long, val size: Int) {
    /** No thumbnail of 160 points has more bytes. */
    val isThumbnail get() = size < 40_000
}

/** What the files of one brand have beyond the standards. All is about the files that are not of the brand, too: then the answer is null or false. */
interface Maker {
    /** Reads a file that is neither a JPEG, nor a TIFF, nor a video: its previews, its [Embedded.turns] and the place of its [Embedded.notes]. */
    suspend fun read(file: Embedded): Boolean = false

    /** Looks for previews in a box of a video. */
    suspend fun box(file: Embedded, box: Box): Boolean = false

    /**
     * The focus over the photo as it lies in the file, from the notes of the maker. [base] is the start of the TIFF that they are in,
     * and [notes] their place from there, or null if the TIFF has nothing else.
     */
    suspend fun focus(file: Embedded, base: Long, notes: Long?): FocusBox? = null

    /** The place of the text (XMP) with the stars, in a file that [read] knows. */
    suspend fun text(file: Embedded): Long? = null
}

/** A box of a video, or of another file in this form. [start] has its first 32 bytes, and [inside] is behind its size and its kind. */
class Box(val kind: String, val start: ByteArray, val inside: Long, val end: Long)

/** Numbers in the order that a TIFF has. */
class Order(private val data: ByteArray, private val little: Boolean) {
    val size get() = data.size
    fun u16(at: Int) = if (little) byte(at) or (byte(at + 1) shl 8) else (byte(at) shl 8) or byte(at + 1)
    fun s16(at: Int) = u16(at).toShort().toInt()
    fun u32(at: Int) = if (little) u16(at).toLong() or (u16(at + 2).toLong() shl 16) else (u16(at).toLong() shl 16) or u16(at + 2).toLong()
    private fun byte(at: Int) = data[at].toInt() and 0xFF
}

/** A number with the high byte first. */
fun ByteArray.big(at: Int, count: Int) = (at until at + count).fold(0L) { sum, i -> (sum shl 8) or (this[i].toLong() and 0xFF) }
fun ByteArray.text(at: Int, count: Int) = CharArray(count) { (this[at + it].toInt() and 0xFF).toChar() }.concatToString()

/**
 * Finds what a camera puts into its photos and videos: the previews, the focus point and the stars. The cameras give any part of a
 * file, and a few small parts are enough for this. With [thumbnailOnly], it stops at the first thumbnail. That
 * is the first preview in most files, so this saves most of the way.
 */
class Embedded(private val makers: List<Maker>, private val thumbnailOnly: Boolean = false, private val part: suspend (at: Long, count: Int) -> ByteArray) {
    /** For a file, or the start of one, that is here already. */
    constructor(makers: List<Maker>, data: ByteArray, thumbnailOnly: Boolean = false) :
        this(makers, thumbnailOnly, { at, count -> data.copyOfRange(minOf(at, data.size.toLong()).toInt(), minOf(at + count, data.size.toLong()).toInt()) })

    var head = ByteArray(0)
        private set
    private val found = mutableListOf<Piece>()
    private val enough get() = thumbnailOnly && found.any { it.isThumbnail }

    /** The quarter turns clockwise until the photo stands upright. The camera writes all pictures as it saw them. */
    var turns = 0

    /** The start of the TIFF with the notes of the maker, and their place from there. */
    var notes: Pair<Long, Long?>? = null

    /** The smallest first. */
    suspend fun previews(): List<Piece> {
        head = part(0, HEAD)
        when {
            head.size < 16 -> {}
            head[0] == 0xFF.toByte() -> jpeg()
            isTiff -> tiff(0)
            makers.any { it.read(this) } -> {}
            head.text(4, 4) == "ftyp" -> video(0, Long.MAX_VALUE)
        }
        return found.filter { it.at > 0 && it.size > 0 }.sortedBy { it.size }
    }

    /** Null for the notes of a camera that has them in an order that nobody knows. */
    suspend fun focus(): FocusBox? {
        head = part(0, HEAD)
        if (head.size < 16) return null
        val base = if (head.text(6, 4) == "Exif") 12L else if (isTiff) 0L else null
        if (base != null) {
            turnBy(entry(base, null, 0x0112))
            notes = entry(base, null, 0x8769)?.let { entry(base, it, 0x927C) }?.let { base to it }
        } else if (makers.none { it.read(this) }) return null
        val (start, place) = notes ?: return null
        return makers.firstNotNullOfOrNull { it.focus(this, start, place) }?.turned(turns)
    }

    /** The stars of a photo, from the text (XMP) after the first segment of a JPEG, at the start of a RAW, or in an entry of its own there. */
    suspend fun stars(): Int {
        head = part(0, 2048)
        if (head.size < 16) return 0
        fun find(near: ByteArray) = Regex("<xmp:Rating>(\\d)|xmp:Rating=\"(\\d)").find(near.text(0, near.size))?.run { groupValues.drop(1).first { it.isNotEmpty() }.toInt() }
        val place = when {
            head[0] == 0xFF.toByte() -> 4L + head.big(4, 2)
            isTiff -> find(head)?.let { return it } ?: entry(0, null, 0x02BC)
            else -> makers.firstNotNullOfOrNull { it.text(this) }
        }
        return place?.let { find(bytes(it, 2048)) } ?: 0
    }

    private val isTiff get() = head.text(0, 2).let { it == "II" || it == "MM" }

    // For the makers

    fun add(at: Long, size: Long) {
        found += Piece(at, size.toInt())
    }

    /** A JPEG that starts a few bytes behind [from]. */
    suspend fun addJpeg(from: Long, to: Long) {
        val start = bytes(from, 64)
        val skip = start.text(0, start.size).indexOf(JPEG)
        if (skip >= 0) add(from + skip, to - from - skip)
    }

    /** Takes the orientation as the EXIF has it. */
    fun turnBy(orientation: Long?) {
        turns = when (orientation?.toInt()) {
            3 -> 2
            6 -> 1
            8 -> 3
            else -> 0
        }
    }

    suspend fun bytes(at: Long, count: Int) = if (at + count <= head.size) head.copyOfRange(at.toInt(), at.toInt() + count) else part(at, count)

    /** Bytes in the order of the TIFF that starts at [base]. */
    suspend fun order(base: Long, at: Long, count: Int) = Order(bytes(at, count), bytes(base, 2).text(0, 2) == "II")

    /** The value of one entry in a directory: a number, or the place of longer data. Null for the place of the directory means the first one. */
    suspend fun entry(base: Long, directory: Long?, tag: Int): Long? {
        val at = base + (directory ?: order(base, base, 8).u32(4))
        val count = order(base, at, 2).u16(0)
        val list = order(base, at + 2, 12 * count)
        val here = (0 until count).find { list.u16(12 * it) == tag }?.times(12) ?: return null
        return if (list.u16(here + 2) == SHORT && list.u32(here + 4) == 1L) list.u16(here + 8).toLong() else list.u32(here + 8)
    }

    /** Goes through the boxes that follow each other, for as long as [next] is true. */
    suspend fun boxes(from: Long, to: Long, next: suspend (Box) -> Boolean) {
        var at = from
        repeat(64) {
            if (at + 8 > to || enough) return
            val start = bytes(at, 32)
            if (start.size < 16) return
            val long = start.big(0, 4) == 1L
            val end = at + if (long) start.big(8, 8) else start.big(0, 4)
            if (!next(Box(start.text(4, 4), start, at + if (long) 16 else 8, end)) || end < at + 8) return
            at = end
        }
    }

    // The standards

    private suspend fun video(from: Long, to: Long): Unit = boxes(from, to) { box ->
        if (box.kind == "moov" || box.kind == "udta") {
            video(box.inside, box.end)
            false
        } else {
            makers.none { it.box(this, box) }
        }
    }

    private suspend fun jpeg() {
        var at = 2L
        while (!enough) {
            val start = bytes(at, 12)
            if (start.size < 12 || start[0] != 0xFF.toByte()) return
            val size = start.big(2, 2).toInt()
            when (start[1].toInt() and 0xFF) {
                0xE1 -> if (start.text(4, 4) == "Exif") tiff(at + 10)
                0xE2 -> if (start.text(4, 3) == "MPF") morePictures(at + 8, order(at + 8, at + 8, size - 6))
                0xDA, 0xDB -> return // the picture itself
            }
            at += 2 + size
        }
    }

    /** The list of the previews behind the picture. The first one of the list is the picture itself. */
    private fun morePictures(base: Long, data: Order) {
        val list = data.u32(4).toInt()
        for (entry in 0 until data.u16(list)) {
            val at = list + 2 + 12 * entry
            if (data.u16(at) != 0xB002) continue
            val pictures = data.u32(at + 8).toInt()
            for (one in 1 until (data.u32(at + 4) / 16).toInt()) {
                val here = pictures + 16 * one
                add(base + data.u32(here + 8), data.u32(here + 4))
            }
        }
    }

    /** The directories of a TIFF: the first ones, and those inside of them. Most RAWs are a TIFF, and so is the EXIF of a JPEG. */
    private suspend fun tiff(base: Long) {
        val waiting = mutableListOf(order(base, base, 8).u32(4))
        var seen = 0
        while (waiting.isNotEmpty() && seen++ < 12 && !enough) {
            val at = base + waiting.removeAt(0)
            val list = order(base, at, 2 + 12 * 32 + 4)
            val count = list.u16(0)
            var picture = 0L
            var strip = 0L
            var compressed = false
            for (entry in 0 until count) {
                val value = list.u32(12 * entry + 10)
                when (list.u16(12 * entry + 2)) {
                    0x0112 -> if (seen == 1) turnBy(list.u16(12 * entry + 10).toLong())
                    0x0103 -> compressed = list.u16(12 * entry + 10) == 6
                    0x0111 -> strip = base + value
                    0x0117 -> if (seen == 1 && compressed && !thumbnailOnly) add(strip, value) // a large JPEG in place of the data of a RAW
                    0x0201 -> picture = base + value
                    0x0202 -> add(picture, value)
                    0x014A -> {
                        val inside = list.u32(12 * entry + 6).toInt()
                        if (inside == 1) waiting += value
                        else order(base, base + value, 4 * inside).let { all -> repeat(inside) { waiting += all.u32(4 * it) } }
                    }
                }
            }
            list.u32(12 * count + 2).takeIf { it > 0 }?.let { waiting += it }
        }
    }

    private fun FocusBox.turned(turns: Int) = when (turns) {
        1 -> FocusBox(1 - y, x, height, width)
        2 -> FocusBox(1 - x, 1 - y, width, height)
        3 -> FocusBox(y, 1 - x, height, width)
        else -> this
    }

    private companion object {
        /** The EXIF of a JPEG can fill 64 KB, with the thumbnail in it. */
        const val HEAD = 1 shl 16
        const val SHORT = 3 // the type of a number with 16 bits
        const val JPEG = "\u00FF\u00D8\u00FF"
    }
}
