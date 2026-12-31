package sightline.canon

import kotlin.time.Instant
import sightline.ptp.Reader

/** A value as the camera sends it: one number of 32 bits, or several for an image format. */
internal typealias Words = List<Long>

/** One thing that happened, out of the list that a Canon gives when the app asks. */
internal class Record(val code: Int, private val data: ByteArray) {
    private fun word(at: Int) = Reader(data, at).u32()

    /** The property that changed. */
    val prop get() = word(0).toInt()

    /** The new value. A text or a table is of no use here, and comes as its first number. */
    fun value(): Words = when {
        prop == CanonProp.ImageFormat -> Reader(data, 4).imageFormat()
        data.size >= 8 -> listOf(word(4))
        else -> Reader(data, 4).run { listOf(List(left) { u8().toLong() shl 8 * it }.sum()) }
    }

    /** The values that the camera takes now. An empty list means that it takes none, and null that the app cannot read the list. */
    fun choices(): List<Words>? {
        if (word(4) != 3L) return null
        val reader = Reader(data, 12)
        return List(word(8).toInt()) { if (prop == CanonProp.ImageFormat) reader.imageFormat() else listOf(reader.u32()) }
    }

    /** Whether a new object is a file, and not a folder. */
    val isFile get() = Reader(data, 8).u16() != FOLDER

    companion object {
        const val FOLDER = 0x3001

        /** Each record starts with its size and its code. An empty one is the last. */
        fun list(data: ByteArray): List<Record> = buildList {
            val reader = Reader(data)
            while (reader.left >= 8) {
                val size = reader.u32().toInt()
                val code = reader.u32().toInt()
                if (size < 8 || size - 8 > reader.left || code == 0) break
                add(Record(code, data.copyOfRange(reader.at, reader.at + size - 8)))
                reader.skip(size - 8)
            }
        }
    }
}

/** One or two kinds of files, each with four numbers: the size of these four, the kind, the size of the picture, and the compression. */
private fun Reader.imageFormat(): Words {
    val count = u32()
    require(count in 1..2) { "$count kinds of files" }
    return listOf(count) + List(4 * count.toInt()) { u32() }
}

/** A file or a folder on a card. */
internal class Entry(val handle: Long, val format: Int, val size: Long, val name: String, val seconds: Long) {
    companion object {
        /** The form of the standard, with the time as a text like 20260131T120000. */
        fun standard(handle: Long, data: ByteArray): Entry {
            val names = Reader(data, 52)
            val name = names.string()
            val seconds = Regex("(\\d{4})(\\d\\d)(\\d\\d)T(\\d\\d)(\\d\\d)(\\d\\d)").find(names.string())?.destructured
                ?.let { (year, month, day, hour, minute, second) -> Instant.parse("$year-$month-${day}T$hour:$minute:${second}Z").epochSeconds } ?: 0
            return Entry(handle, Reader(data, 4).u16(), Reader(data, 8).u32(), name, seconds)
        }

        /** The newer form of the list has 8 bytes for the size of a file, and the name and the time 4 bytes later. */
        fun list(data: ByteArray, long: Boolean): List<Entry> {
            if (data.size < 4) return emptyList()
            val shift = if (long) 4 else 0
            var at = 4
            return buildList {
                while (at + 4 <= data.size) {
                    val size = Reader(data, at).u32().toInt()
                    if (size < 8 || at + size > data.size) break
                    if (size >= 56 + shift) add(
                        Entry(
                            handle = Reader(data, at + 4).u32(), format = Reader(data, at + 12).u16(),
                            size = Reader(data, at + 24).run { if (long) u64() else u32() },
                            name = Reader(data, at + 36 + shift).run { List(16) { u8().toChar() } }.takeWhile { it != '\u0000' }.toCharArray().concatToString(),
                            seconds = Reader(data, at + 52 + shift).u32(),
                        ),
                    )
                    at += size
                }
            }
        }
    }
}
