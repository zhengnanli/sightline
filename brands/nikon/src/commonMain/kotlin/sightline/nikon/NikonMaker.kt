package sightline.nikon

import sightline.camera.Box
import sightline.camera.Embedded
import sightline.camera.FocusBox
import sightline.camera.Maker
import sightline.camera.text

/** The notes in the EXIF of a Nikon, and the previews in its videos. */
internal object NikonMaker : Maker {
    /** A thumbnail (NCTH) and a preview (NCVW) are in a box of their own. */
    override suspend fun box(file: Embedded, box: Box): Boolean {
        if (box.kind != "NCDT") return false
        file.boxes(box.inside, box.end) {
            if (it.kind == "NCTH" || it.kind == "NCVW") file.add(it.inside, it.end - it.inside)
            true
        }
        return true
    }

    /** The notes are a TIFF of their own. The first cameras of the Z line have them in another order, and give null. */
    override suspend fun focus(file: Embedded, base: Long, notes: Long?): FocusBox? {
        if (notes == null || file.bytes(base + notes, 5).text(0, 5) != "Nikon") return null
        val start = base + notes + 10
        val place = start + (file.entry(start, null, 0xB7) ?: return null)
        val info = file.order(start, place, 0x4A)
        if (info.size < 0x4A || file.bytes(place, 2).text(0, 2) != "04") return null
        val (width, height, x, y, boxWidth) = List(5) { info.u16(0x3E + 2 * it).toFloat() }
        if (width == 0f || height == 0f || x == 0f) return null
        return FocusBox(x / width, y / height, boxWidth / width, info.u16(0x48) / height)
    }
}
