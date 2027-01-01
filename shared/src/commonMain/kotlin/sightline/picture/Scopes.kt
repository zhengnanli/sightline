package sightline.picture

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import kotlin.math.sqrt
import sightline.camera.Curve

enum class Scope(val title: String) { Waveform("Waveform"), Parade("RGB parade"), Histogram("Histogram") }

/** Draws scopes of the signal of the camera, before the LUT, from a small copy of the picture. */
class Scopes {
    private val small = ImageBitmap(WIDTH, HEIGHT)
    private val canvas = Canvas(small)
    private val paint = Paint().apply { filterQuality = FilterQuality.Low }
    private val pixels = IntArray(WIDTH * HEIGHT)

    /** Takes a picture for the questions below. */
    fun take(picture: ImageBitmap) {
        canvas.drawImageRect(
            picture, IntOffset.Zero, IntSize(picture.width, picture.height), IntOffset.Zero, IntSize(WIDTH, HEIGHT), paint,
        )
        small.readPixels(pixels)
    }

    fun draw(scope: Scope): ImageBitmap = when (scope) {
        Scope.Waveform -> trace(1) { pixel, _ -> luma(pixel) }
        Scope.Parade -> trace(3) { pixel, channel -> pixel shr 16 - 8 * channel and 0xFF }
        Scope.Histogram -> histogram()
    }

    /** How many percent of the picture are black, and how many are clipped. The false colors have the same limits. */
    fun ends(curve: Curve): Pair<Int, Int> {
        val black = when (curve) { // the signal of 6 stops below gray
            Curve.Rec709 -> 0.0127f
            Curve.NLog -> 0.138f
            Curve.Hlg -> 0.0475f
        } * 255
        fun percent(which: (Int) -> Boolean) = (pixels.count { which(luma(it)) } * 100f / pixels.size).roundToInt()
        return percent { it < black } to percent { it > 0.975f * 255 }
    }

    /** For each column of the picture, how often each level is in it. */
    private inline fun trace(parts: Int, level: (pixel: Int, part: Int) -> Int): ImageBitmap {
        val counts = IntArray(WIDTH * LEVELS)
        for (at in pixels.indices) for (part in 0 until parts) {
            val x = (at % WIDTH + part * WIDTH) / parts
            counts[(LEVELS - 1 - level(pixels[at], part) / 2) * WIDTH + x]++
        }
        return bitmapOf(IntArray(counts.size) { at ->
            val strength = (counts[at] * 60 / parts).let { it * 255 / (it + 150) }
            strength shl 24 or if (parts == 1) 0xE4F0E4 else CHANNELS[at % WIDTH * parts / WIDTH]
        }, WIDTH, LEVELS)
    }

    private fun histogram(): ImageBitmap {
        val counts = Array(3) { IntArray(WIDTH) }
        for (pixel in pixels) for (channel in 0..2) counts[channel][pixel shr 16 - 8 * channel and 0xFF]++
        // The ends hold all clipped pixels, so they do not decide the scale. The root shows small counts
        val top = sqrt(counts.maxOf { channel -> channel.slice(2 until WIDTH - 2).max() }.coerceAtLeast(1).toFloat())
        return bitmapOf(IntArray(WIDTH * LEVELS) { at ->
            val height = LEVELS - at / WIDTH
            var color = 0
            for (channel in 0..2) if (sqrt(counts[channel][at % WIDTH].toFloat()) / top * LEVELS >= height) color = color or CHANNELS[channel]
            if (color == 0) 0 else 0xC0 shl 24 or color
        }, WIDTH, LEVELS)
    }

    private fun luma(pixel: Int) =
        ((pixel shr 16 and 0xFF) * 2126 + (pixel shr 8 and 0xFF) * 7152 + (pixel and 0xFF) * 722) / 10000

    private companion object {
        const val WIDTH = 256
        const val HEIGHT = 144
        const val LEVELS = 128
        val CHANNELS = intArrayOf(0xFF5A50, 0x5FD968, 0x5C8CFF)
    }
}
