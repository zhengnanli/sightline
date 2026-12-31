package sightline.nikon

import sightline.camera.FocusBox
import sightline.camera.Frame

/**
 * A live picture of a Nikon: a header with big-endian numbers, then a JPEG. The header has 1024 bytes on the cameras
 * since the Z 8, the Z f too, and 512 bytes on the first ones, where the fields after the focus boxes are elsewhere.
 */
internal class LiveImage(private val data: ByteArray) {
    private val start = listOf(1024, 512).firstOrNull(::jpegAt) ?: (0..minOf(4096, data.size - 3)).first(::jpegAt)
    private val long = start == 1024
    val width = u16(16)
    val height = u16(18)

    /** The part of the whole that a magnified picture shows: its size and its middle. */
    private val partWidth = u16(20).takeIf { it in 1..width } ?: width
    private val partHeight = u16(22).takeIf { it in 1..height } ?: height
    private val left = if (partWidth == width) 0 else u16(24) - partWidth / 2
    private val top = if (partHeight == height) 0 else u16(26) - partHeight / 2

    /** The place in the whole picture for one in the part, from 0 to 1. */
    fun place(x: Float, y: Float) = (left + x * partWidth).toLong() to (top + y * partHeight).toLong()

    /** Null if the header does not say. */
    val recording: Boolean? = if (long) data[828].toInt() == 1 else null

    fun frame() = Frame(
        jpeg = data.copyOfRange(start, end()),
        boxes = boxes(),
        inFocus = start >= 512 && data[42].toInt() == 2,
        roll = if (long) degrees(840) else null,
        sound = if (long) listOf(826, 827, 824, 825).map { (data[it].toInt() and 0xFF).coerceAtMost(14) / 14f } else null,
        recordLeft = if (recording == true) (u32(816) / 1000).toInt().takeIf { it in 0..7500 } else null,
        zoom = width / partWidth.coerceAtLeast(1).toFloat(),
    )

    private fun end(): Int {
        val length = u32(12)
        return if (length > 0 && start + length <= data.size) start + length.toInt() else data.size
    }

    private fun boxes(): List<FocusBox> {
        if (start < 512 || width == 0 || height == 0) return emptyList()
        val count = (data[44].toInt() and 0xFF).coerceIn(1, 32)
        return List(count) { 48 + 8 * it }
            .filter { it + 8 <= start && u16(it) > 0 && u16(it + 2) > 0 }
            .map {
                FocusBox(
                    x = (u16(it + 4) - left) / partWidth.toFloat(), y = (u16(it + 6) - top) / partHeight.toFloat(),
                    width = u16(it) / partWidth.toFloat(), height = u16(it + 2) / partHeight.toFloat(),
                )
            }
    }

    /** A signed number with 16 bits after the point. All ones mean that the camera does not know. */
    private fun degrees(at: Int): Float? {
        val raw = u32(at)
        if (raw == 0xFFFFFFFF) return null
        val turn = raw.toInt() / 65536f % 360
        return if (turn > 180) turn - 360 else if (turn < -180) turn + 360 else turn
    }

    private fun jpegAt(at: Int) = at + 2 < data.size &&
        data[at] == 0xFF.toByte() && data[at + 1] == 0xD8.toByte() && data[at + 2] == 0xFF.toByte()

    private fun u16(at: Int) = (data[at].toInt() and 0xFF shl 8) or (data[at + 1].toInt() and 0xFF)
    private fun u32(at: Int) = (u16(at).toLong() shl 16) or u16(at + 2).toLong()
}
