package sightline.ptp

/** Reads the little-endian numbers and the strings of PTP. Throws [IndexOutOfBoundsException] past the end. */
class Reader(val bytes: ByteArray, var at: Int = 0) {
    val left get() = bytes.size - at

    fun u8() = bytes[at++].toInt() and 0xFF
    fun u16() = u8() or (u8() shl 8)
    fun u32() = u16().toLong() or (u16().toLong() shl 16)
    fun u64() = u32() or (u32() shl 32)
    fun skip(count: Int) { at += count }

    /** One byte with the number of characters, then UTF-16 that ends with a zero. */
    fun string(): String {
        val text = CharArray(u8()) { u16().toChar() }
        return text.concatToString().trimEnd('\u0000')
    }

    fun codes(): Set<Int> = List(u32().toInt()) { u16() }.toSet()
}

class Writer {
    private var buffer = ByteArray(64)
    private var size = 0

    fun u8(value: Int) = apply {
        if (size == buffer.size) buffer = buffer.copyOf(size * 2)
        buffer[size++] = value.toByte()
    }

    /** The low [count] bytes of [value]. */
    fun number(value: Long, count: Int) = apply { repeat(count) { u8((value shr (8 * it)).toInt()) } }
    fun u16(value: Int) = number(value.toLong(), 2)
    fun u32(value: Long) = number(value, 4)
    fun bytes(data: ByteArray) = apply { data.forEach { u8(it.toInt()) } }

    fun string(text: String) = apply {
        if (text.isEmpty()) {
            u8(0)
        } else {
            u8(text.length + 1)
            text.forEach { u16(it.code) }
            u16(0)
        }
    }

    fun done(): ByteArray = buffer.copyOf(size)
}
