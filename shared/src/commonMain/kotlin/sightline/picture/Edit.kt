package sightline.picture

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** What the user can turn at a photo. [steps] of [step] go to each side of 0. */
enum class Adjust(val title: String, val step: Float, val steps: Int) {
    Exposure("Exposure", 0.1f, 20),
    Contrast("Contrast", 5f, 20),
    Highlights("Highlights", 5f, 20),
    Shadows("Shadows", 5f, 20),
    Warmth("Warmth", 5f, 20),
    Color("Color", 5f, 20),
    Straighten("Straighten", 0.5f, 30),
}

/** What the user did to a photo. */
data class Edit(
    val steps: Map<Adjust, Int> = emptyMap(),
    /** Width by height of the new photo, or null for that of the old one. */
    val ratio: Float? = null,
    /** Turns to the right. */
    val turns: Int = 0,
    val zoom: Float = 1f,
    /** The place in the old photo that is the middle of the new one, from 0 to 1. */
    val middle: Offset = Offset(0.5f, 0.5f),
) {
    fun value(what: Adjust) = (steps[what] ?: 0) * what.step

    /** The part of a photo of this size that stays. */
    fun cut(width: Int, height: Int): Cut {
        val angle = ((turns * 90 + value(Adjust.Straighten)) * PI / 180).toFloat()
        val across = abs(cos(angle))
        val up = abs(sin(angle))
        val shape = ratio ?: if (turns % 2 == 0) width / height.toFloat() else height / width.toFloat()
        // The corners of the new photo stay inside of the old one
        val tall = min(width / (shape * across + up), height / (shape * up + across)) / zoom
        val wide = tall * shape
        val roomX = (wide * across + tall * up) / 2
        val roomY = (wide * up + tall * across) / 2
        fun inside(at: Float, room: Float, all: Int) = if (2 * room >= all) all / 2f else at.coerceIn(room, all - room)
        return Cut(wide, tall, angle, inside(middle.x * width, roomX, width), inside(middle.y * height, roomY, height))
    }

    /** The finger moved the photo by [pan], in pixels of the new photo, and [grow] is what two fingers did. */
    fun moved(pan: Offset, grow: Float, width: Int, height: Int): Edit {
        val from = cut(width, height).run { Offset(x, y) - turnBack(pan) }
        val new = copy(zoom = (zoom * grow).coerceIn(1f, 8f), middle = Offset(from.x / width, from.y / height))
        return new.cut(width, height).let { new.copy(middle = Offset(it.x / width, it.y / height)) }
    }
}

/** A frame in a photo: its size, its angle to the right, and its middle. All in pixels of the photo. */
class Cut(val width: Float, val height: Float, val angle: Float, val x: Float, val y: Float) {
    fun turnBack(way: Offset) = Offset(cos(angle) * way.x + sin(angle) * way.y, cos(angle) * way.y - sin(angle) * way.x)
}

/** Draws an [Edit]. */
class Darkroom {
    private val program = PictureProgram(SOURCE)

    /** The shader has the size of the [cut]. */
    fun shader(photo: ImageBitmap, edit: Edit, cut: Cut): Shader {
        program.picture("photo", photo)
        program.number("frame", cut.width, cut.height)
        program.number("place", cos(cut.angle), sin(cut.angle), cut.x, cut.y)
        program.number("exposure", edit.value(Adjust.Exposure))
        program.number("warmth", edit.value(Adjust.Warmth) / 100)
        program.number("tones", edit.value(Adjust.Shadows) / 100, edit.value(Adjust.Highlights) / 100, edit.value(Adjust.Contrast) / 100)
        program.number("color", 1 + edit.value(Adjust.Color) / 100)
        return program.shader()
    }
}

private const val SOURCE = """
uniform shader photo;
uniform float2 frame;
uniform float4 place;
uniform float exposure;
uniform float warmth;
uniform float3 tones;
uniform float color;

float luma(float3 c) { return dot(c, float3(0.2126, 0.7152, 0.0722)); }

half4 main(float2 at) {
    float2 d = at - frame * 0.5;
    float3 c = float3(photo.eval(float2(place.x * d.x + place.y * d.y, place.x * d.y - place.y * d.x) + place.zw).rgb);

    // Exposure and warmth change the light. A gain on light is a gain on the signal, too, because the curve is a power
    float3 gain = exp2(exposure + warmth * float3(0.35, 0.0, -0.5));
    c = min(c * pow(gain, float3(1.0 / 2.2)), float3(1.0));

    // Shadows and highlights move their part of the scale, and keep black and white
    float old = luma(c);
    float up = 1.6 * (tones.x * old * pow(1.0 - old, 3.0) + tones.y * pow(old, 3.0) * (1.0 - old));
    c = clamp(c * (old + up) / max(old, 0.001), 0.0, 1.0);

    float3 curve = c * c * (3.0 - 2.0 * c);
    c = tones.z > 0.0 ? mix(c, curve, tones.z) : mix(c, 0.25 + 0.5 * c, -tones.z);
    c = mix(float3(luma(c)), c, color);
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}
"""

/**
 * A new JPEG with the EXIF of the old one: the camera, the lens, the time and the place. The new photo stands upright, so the
 * turn goes. The thumbnail goes too, because it shows the old photo.
 */
fun withFacts(jpeg: ByteArray, old: ByteArray): ByteArray {
    fun big(at: Int) = (old[at].toInt() and 0xFF shl 8) or (old[at + 1].toInt() and 0xFF)
    var at = 2
    while (at + 10 < old.size && old[at] == 0xFF.toByte() && old[at + 1] != 0xDA.toByte()) {
        val end = at + 2 + big(at + 2)
        if (old[at + 1] == 0xE1.toByte() && old.decodeToString(at + 4, at + 8) == "Exif" && end <= old.size) {
            return jpeg.copyOf(2) + upright(old.copyOfRange(at, end)) + jpeg.copyOfRange(2, jpeg.size)
        }
        at = end
    }
    return jpeg
}

private fun upright(exif: ByteArray): ByteArray {
    val base = 10 // the TIFF starts behind the marker, the size and the name
    val little = exif[base] == 'I'.code.toByte()
    fun number(at: Int, count: Int) = (0 until count).sumOf { (exif[at + it].toLong() and 0xFF) shl 8 * if (little) it else count - 1 - it }.toInt()
    val list = base + number(base + 4, 4)
    val count = number(list, 2)
    for (entry in 0 until count) {
        val place = list + 2 + 12 * entry
        if (number(place, 2) != 0x0112) continue
        val size = if (number(place + 2, 2) == 4) 4 else 2
        for (i in 0 until 4) exif[place + 8 + i] = 0
        exif[place + 8 + if (little) 0 else size - 1] = 1
    }
    for (i in 0 until 4) exif[list + 2 + 12 * count + i] = 0 // no second directory
    return exif
}
