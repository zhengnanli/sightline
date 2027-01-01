package sightline.picture

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import sightline.camera.Taste

/** [shown] is the look that the photo has already. It goes off first, as well as the 8 bits of a photo allow. */
fun Taste.draw(photo: ImageBitmap, width: Int, shown: Taste? = null): ImageBitmap {
    val height = photo.height * width / photo.width
    val small = ImageBitmap(width, height)
    Canvas(small).drawImageRect(
        photo, IntOffset.Zero, IntSize(photo.width, photo.height), IntOffset.Zero, IntSize(width, height), Paint().apply { filterQuality = FilterQuality.Medium },
    )
    val pixels = IntArray(width * height).also(small::readPixels)
    for (at in pixels.indices) pixels[at] = change(shown?.undo(pixels[at]) ?: pixels[at])
    return bitmapOf(pixels, width, height)
}

/** The same as a LUT, for the live picture. */
fun Taste.lut(shown: Taste? = null): Lut {
    val size = 33
    val colors = FloatArray(3 * size * size * size)
    fun level(step: Int) = step * 255 / (size - 1)
    for (at in 0 until size * size * size) {
        val pixel = level(at % size) shl 16 or (level(at / size % size) shl 8) or level(at / size / size)
        val new = change(shown?.undo(pixel) ?: pixel)
        for (channel in 0..2) colors[3 * at + channel] = (new shr 16 - 8 * channel and 0xFF) / 255f
    }
    return Lut(size, colors)
}
