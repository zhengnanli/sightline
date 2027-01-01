package sightline.camera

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

    /** The pixel without this look, as well as the 8 bits of a photo allow. */
    fun undo(pixel: Int): Int {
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

    /** The pixel with this look. */
    fun change(pixel: Int): Int {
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
