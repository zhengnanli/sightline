package sightline.canon

import sightline.camera.FocusBox
import sightline.camera.Frame
import sightline.ptp.Reader

/** A live picture of a Canon: pieces with their size and their number. The JPEG has another number on each line of cameras. */
internal class LiveImage(data: ByteArray, private val zoom: Int) {
    private var jpeg: ByteArray? = null
    private var width = 0L
    private var height = 0L
    private var left = 0L
    private var top = 0L

    /** State, kind, left, top, width and height of each focus frame, in points of the sensor. */
    private var frames = emptyList<List<Long>>()

    init {
        val reader = Reader(data)
        while (reader.left >= 8) {
            val size = reader.u32().toInt() - 8
            val number = reader.u32().toInt()
            if (size < 0 || size > reader.left) break
            val piece = Reader(data, reader.at)
            when {
                size > 2 && isJpeg(data, reader.at) -> if (jpeg == null) jpeg = data.copyOfRange(reader.at, reader.at + size)
                number == ZOOM_PLACE && size >= 8 -> {
                    left = piece.u32()
                    top = piece.u32()
                }
                number == FRAMES && size >= 4 -> frames = List(minOf(piece.u32(), (size - 4) / 24L).toInt()) { List(6) { piece.u32() } }
                number == SENSOR && size >= 8 -> {
                    width = piece.u32()
                    height = piece.u32()
                }
            }
            reader.skip(size)
        }
    }

    val ready get() = jpeg != null

    /** Whether the camera says how large its sensor is. Without that, no place in the picture has a meaning for it. */
    val measured get() = width > 0 && height > 0

    /** The place on the sensor for one in the picture, from 0 to 1. */
    fun place(x: Float, y: Float) = (originX + x * width / zoom).toLong() to (originY + y * height / zoom).toLong()

    /** The corner of a magnified part with its middle here. */
    fun corner(x: Long, y: Long, zoom: Int): Pair<Long, Long> {
        val (wide, high) = width / zoom to height / zoom
        return (x - wide / 2).coerceIn(0, width - wide) to (y - high / 2).coerceIn(0, height - high)
    }

    /** The middle of the frame that the camera uses, or else of the picture. */
    fun focus(): Pair<Long, Long> = frames.filter { it[0] != 0L }.maxByOrNull { it[0] and SHARP }?.let { it[2] + it[4] / 2 to it[3] + it[5] / 2 } ?: (width / 2 to height / 2)

    fun frame() = Frame(
        jpeg = jpeg!!,
        boxes = if (!measured) emptyList() else frames.filter { it[0] != 0L }.map { (_, _, x, y, wide, high) ->
            FocusBox(
                x = (x + wide / 2 - originX) * zoom / width.toFloat(), y = (y + high / 2 - originY) * zoom / height.toFloat(),
                width = wide * zoom / width.toFloat(), height = high * zoom / height.toFloat(),
            )
        },
        inFocus = frames.any { it[0] and SHARP != 0L },
        zoom = zoom.toFloat(),
    )

    private val originX get() = if (zoom == 1) 0 else left
    private val originY get() = if (zoom == 1) 0 else top

    private operator fun <T> List<T>.component6() = this[5]

    private companion object {
        const val ZOOM_PLACE = 5
        const val FRAMES = 8
        const val SENSOR = 14

        /** In the state of a frame: 1 is in focus, and 4 follows a subject. */
        const val SHARP = 5L

        fun isJpeg(data: ByteArray, at: Int) = data[at] == 0xFF.toByte() && data[at + 1] == 0xD8.toByte() && data[at + 2] == 0xFF.toByte()
    }
}
