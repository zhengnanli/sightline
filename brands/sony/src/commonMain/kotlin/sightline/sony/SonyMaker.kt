package sightline.sony

import sightline.camera.Embedded
import sightline.camera.FocusBox
import sightline.camera.Maker
import sightline.camera.text

/** The notes in the EXIF of a Sony. They have a head in a JPEG and none in an ARW, and their places count from the start of the TIFF. */
internal object SonyMaker : Maker {
    override suspend fun focus(file: Embedded, base: Long, notes: Long?): FocusBox? {
        if (notes == null) return null
        val directory = if (file.bytes(base + notes, 4).text(0, 4) == "SONY") notes + 12 else notes
        val (width, height, x, y) = file.numbers(base, directory, 0x2027, 4) ?: return null
        val (wide, high, known) = file.numbers(base, directory, 0x2037, 3) ?: return null
        if (width == 0 || height == 0 || known == 0) return null // the camera then gives the middle of the photo
        return FocusBox(x / width.toFloat(), y / height.toFloat(), wide / width.toFloat(), high / height.toFloat())
    }

    private suspend fun Embedded.numbers(base: Long, directory: Long, tag: Int, count: Int): List<Int>? {
        val place = entry(base, directory, tag) ?: return null
        val data = order(base, base + place, 2 * count)
        return if (data.size < 2 * count) null else List(count) { data.u16(2 * it) }
    }
}
