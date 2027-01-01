package sightline.picture

import kotlin.math.cbrt
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import sightline.camera.CameraMessage

/** A table that gives each color a new color. [colors] has red, green and blue from 0 to 1, and red changes first. */
class Lut(val size: Int, val colors: FloatArray) {
    /** One square of red and green for each blue, side by side: the form that the shader reads. */
    fun strip() = IntArray(size * size * size) { at ->
        val x = at % (size * size)
        val entry = 3 * (x % size + size * (at / (size * size)) + size * size * (x / size))
        fun byte(channel: Int) = (colors[entry + channel].coerceIn(0f, 1f) * 255).roundToInt()
        (0xFF shl 24) or (byte(0) shl 16) or (byte(1) shl 8) or byte(2)
    }

    companion object {
        /** Reads a .cube file. Throws a [CameraMessage] with the reason for the user. */
        fun parse(text: String): Lut {
            var size = 0
            val colors = ArrayList<Float>()
            for (line in text.lineSequence().map { it.trim() }) {
                val words = line.split(' ', '\t').filter { it.isNotEmpty() }
                when {
                    words.isEmpty() || line.startsWith("#") -> {}
                    words[0] == "LUT_1D_SIZE" -> throw CameraMessage("This is a 1D LUT. The app needs a 3D LUT")
                    words[0] == "LUT_3D_SIZE" -> size = words.getOrNull(1)?.toIntOrNull() ?: 0
                    words[0] == "DOMAIN_MIN" -> if (words.drop(1).any { it.toFloatOrNull() != 0f }) throw CameraMessage("The LUT does not start at 0")
                    words[0] == "DOMAIN_MAX" -> if (words.drop(1).any { it.toFloatOrNull() != 1f }) throw CameraMessage("The LUT does not end at 1")
                    words.size == 3 && words[0].toFloatOrNull() != null -> words.forEach { word ->
                        colors += word.toFloatOrNull() ?: throw CameraMessage("The LUT has a line that is not a color: %1", line)
                    }
                }
            }
            if (size !in 2..65) throw CameraMessage("This is not a 3D LUT with 2 to 65 steps")
            if (colors.size != 3 * size * size * size) throw CameraMessage("The LUT is not complete")
            return Lut(size, colors.toFloatArray())
        }

        /** N-Log to Rec.709, from Nikon's specification of N-Log, with a soft end for the highlights. */
        val nLogToRec709: Lut by lazy {
            val size = 33
            val colors = FloatArray(3 * size * size * size)
            for (at in 0 until size * size * size) {
                val r = nLogLight(at % size / (size - 1f))
                val g = nLogLight(at / size % size / (size - 1f))
                val b = nLogLight(at / size / size / (size - 1f))
                // N-Log has the primaries of BT.2020
                colors[3 * at] = rec709(1.6605f * r - 0.5876f * g - 0.0728f * b)
                colors[3 * at + 1] = rec709(-0.1246f * r + 1.1329f * g - 0.0083f * b)
                colors[3 * at + 2] = rec709(-0.0182f * r - 0.1006f * g + 1.1187f * b)
            }
            Lut(size, colors)
        }

        /** Light, where gray is 0.18, for a signal from 0 to 1. */
        fun nLogLight(signal: Float): Float {
            val code = signal * 1023
            return if (code < 452) (code / 650).pow(3) - 0.0075f else exp((code - 619) / 150)
        }

        fun nLogSignal(light: Float): Float =
            (if (light < 0.328f) 650 * cbrt(light + 0.0075f) else 150 * kotlin.math.ln(light) + 619) / 1023

        private fun rec709(light: Float): Float {
            val soft = if (light < 0.5f) light.coerceAtLeast(0f) else 1 - 0.5f * exp(1 - 2 * light)
            return if (soft < 0.018f) 4.5f * soft else 1.099f * soft.pow(0.45f) - 0.099f
        }
    }
}
