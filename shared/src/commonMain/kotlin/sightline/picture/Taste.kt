package sightline.picture

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * About what a recipe does to a photo, to choose one without the camera. The camera does the exact work.
 * [curve] gives the new level, from 0 to 1, for each level of a photo with 8 bits. [hue] is in degrees.
 */
class Taste(
    private val curve: FloatArray = FloatArray(256) { it / 255f }, saturation: Float = 1f, hue: Float = 0f,
    /** How much red, green and blue give to the gray, for black and white. */
    private val gray: List<Float>? = null,
    /** The blue and the red of the toning. */
    private val toning: Pair<Float, Float>? = null,
) {
    private val across = cos(hue * PI / 180).toFloat() * saturation
    private val up = sin(hue * PI / 180).toFloat() * saturation

    /** For each level that the curve gives, the one that it came from. */
    private val back by lazy { IntArray(256) { level -> curve.indexOfFirst { it * 255 >= level - 0.5f }.let { if (it < 0) 255 else it } } }

    /** Nobody gets the colors back from black and white. */
    val canGoBack get() = gray == null && across * across + up * up > 0.01f

    /** [shown] is the look that the photo has already. It goes off first, as well as the 8 bits of a photo allow. */
    fun draw(photo: ImageBitmap, width: Int, shown: Taste? = null): ImageBitmap {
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
    fun lut(shown: Taste? = null): Lut {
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

    private fun undo(pixel: Int): Int {
        val red = (pixel shr 16 and 0xFF) / 255f
        val green = (pixel shr 8 and 0xFF) / 255f
        val blue = (pixel and 0xFF) / 255f
        val light = 0.299f * red + 0.587f * green + 0.114f * blue
        val b = 0.564f * (blue - light)
        val r = 0.713f * (red - light)
        val size = across * across + up * up
        val now = rgb(light, (across * b + up * r) / size, (across * r - up * b) / size)
        return 0xFF shl 24 or (back[now shr 16 and 0xFF] shl 16) or (back[now shr 8 and 0xFF] shl 8) or back[now and 0xFF]
    }

    private fun change(pixel: Int): Int {
        val red = curve[pixel shr 16 and 0xFF]
        val green = curve[pixel shr 8 and 0xFF]
        val blue = curve[pixel and 0xFF]
        val light: Float
        val toBlue: Float
        val toRed: Float
        if (gray == null) {
            light = 0.299f * red + 0.587f * green + 0.114f * blue
            val b = 0.564f * (blue - light)
            val r = 0.713f * (red - light)
            toBlue = across * b - up * r
            toRed = up * b + across * r
        } else {
            light = gray[0] * red + gray[1] * green + gray[2] * blue
            val part = minOf(1f, 12 * light, 12 * (1 - light)) // black and white stay
            toBlue = (toning?.first ?: 0f) * part
            toRed = (toning?.second ?: 0f) * part
        }
        return rgb(light, toBlue, toRed)
    }

    private fun rgb(light: Float, toBlue: Float, toRed: Float): Int {
        fun level(value: Float) = (value * 255 + 0.5f).toInt().coerceIn(0, 255)
        return 0xFF shl 24 or (level(light + 1.403f * toRed) shl 16) or (level(light - 0.344f * toBlue - 0.714f * toRed) shl 8) or level(light + 1.773f * toBlue)
    }
}
