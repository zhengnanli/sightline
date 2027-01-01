package sightline.canon

import sightline.camera.Box
import sightline.camera.Embedded
import sightline.camera.FocusBox
import sightline.camera.Maker
import sightline.camera.big
import sightline.camera.text

/** The notes in the EXIF of a Canon, the thumbnail in its videos, and its RAW with the ending CR3, which has the form of a video. */
internal object CanonMaker : Maker {
    private val Embedded.isCr3 get() = head.text(4, 8) == "ftypcrx "

    override suspend fun read(file: Embedded): Boolean {
        if (file.isCr3) cr3(file, 0, Long.MAX_VALUE)
        return file.isCr3
    }

    /** The facts of Canon come first, with the thumbnail. A preview comes after them, and the first track has the photo as a large JPEG. */
    private suspend fun cr3(file: Embedded, from: Long, to: Long) {
        var size = 0L // of the first sample of a track
        file.boxes(from, to) { box ->
            when (box.kind) {
                "moov", "trak", "mdia", "minf", "stbl" -> cr3(file, box.inside, box.end)
                "uuid" -> when (box.start.big(8, 4)) {
                    FACTS -> cr3(file, box.inside + 16, box.end)
                    PREVIEW -> cr3(file, box.inside + 24, box.end)
                }
                "THMB", "PRVW" -> file.addJpeg(box.inside, box.end)
                "CMT1" -> file.turnBy(file.entry(box.inside, null, 0x0112))
                "CMT3" -> file.notes = box.inside to null
                "stsz" -> size = box.start.big(12, 4).takeIf { it > 0 } ?: box.start.big(20, 4)
                "co64" -> box.start.big(16, 8).let { file.addJpeg(it, it + size) }
            }
            box.kind != "mdat"
        }
    }

    override suspend fun box(file: Embedded, box: Box): Boolean {
        if (box.kind != "uuid" || box.start.big(8, 4) != FACTS) return false
        file.boxes(box.inside + 16, box.end) { facts ->
            if (facts.kind == "CNTH") file.boxes(facts.inside, facts.end) {
                file.addJpeg(it.inside, it.end)
                true
            }
            true
        }
        return true
    }

    /** All focus points with their sizes and places, which count from the middle and up, then a bit for each one in focus. The box holds these. */
    override suspend fun focus(file: Embedded, base: Long, notes: Long?): FocusBox? {
        val at = base + (file.entry(base, notes, 0x26) ?: file.entry(base, notes, 0x3C) ?: return null)
        val start = file.order(base, at, 16)
        val points = start.u16(4)
        val (width, height) = listOf(start.u16(12).toFloat(), start.u16(14).toFloat())
        if (width == 0f || height == 0f) return null
        val all = file.order(base, at + 16, 8 * points + 2 * ((points + 15) / 16))
        val sharp = (0 until points).filter { all.u16(8 * points + 2 * (it / 16)) shr it % 16 and 1 == 1 && all.u16(2 * it) > 0 }
        if (sharp.isEmpty()) return null
        fun value(list: Int, point: Int) = all.s16(2 * (list * points + point)).toFloat()
        val left = sharp.minOf { value(2, it) - value(0, it) / 2 }
        val right = sharp.maxOf { value(2, it) + value(0, it) / 2 }
        val top = sharp.maxOf { value(3, it) + value(1, it) / 2 }
        val bottom = sharp.minOf { value(3, it) - value(1, it) / 2 }
        return FocusBox(0.5f + (left + right) / 2 / width, 0.5f - (top + bottom) / 2 / height, (right - left) / width, (top - bottom) / height)
    }

    /** The box with the text is the first one after the facts. */
    override suspend fun text(file: Embedded): Long? = if (file.isCr3) 24 + file.head.big(24, 4) else null

    private const val FACTS = 0x85C0B687
    private const val PREVIEW = 0xEAF42B5E
}
