package sightline.picture

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shader
import sightline.camera.Curve
import sightline.tr

/** A program for the graphics chip, in the language that Android and Skia share. */
expect class PictureProgram(source: String) {
    fun number(name: String, vararg values: Float)
    fun picture(name: String, picture: ImageBitmap)

    /** Like [picture], but the colors are data that no color management may touch. */
    fun table(name: String, table: ImageBitmap)
    fun shader(): Shader
}

/** An opaque or transparent picture from colors as 0xAARRGGBB. */
expect fun bitmapOf(pixels: IntArray, width: Int, height: Int): ImageBitmap

/** With little loss. */
expect fun jpegOf(picture: ImageBitmap): ByteArray

/** What to draw on the picture. */
data class Look(
    val lut: ImageBitmap? = null,
    val curve: Curve = Curve.Rec709,
    val falseColor: Boolean = false,
    /** Percent of the signal, or null for no zebra. */
    val zebra: Int? = null,
    /** From 1, only the sharpest edges, to 3. Null for no peaking. */
    val peaking: Int? = null,
    val peakingColor: Color = Color.Red,
)

/** Applies a [Look] to the live picture. The false colors, the zebra and the peaking judge the signal before the LUT. */
class Monitor {
    private val program = PictureProgram(SOURCE)
    private val noLut = bitmapOf(IntArray(8) { -1 }, 4, 2)

    /** The shader has the size of the picture in pixels. */
    fun shader(picture: ImageBitmap, look: Look): Shader {
        program.picture("picture", picture)
        program.table("lut", look.lut ?: noLut)
        program.number("lutSize", (look.lut?.height ?: 0).toFloat())
        program.number("curve", look.curve.ordinal.toFloat())
        program.number("falseColor", if (look.falseColor) 1f else 0f)
        program.number("zebra", (look.zebra ?: 0) / 100f)
        program.number("peaking", look.peaking?.let { floatArrayOf(0.34f, 0.2f, 0.11f)[it - 1] } ?: 0f)
        program.number("peakingColor", look.peakingColor.red, look.peakingColor.green, look.peakingColor.blue)
        return program.shader()
    }
}

/** The colors of the false color, and the stops from gray where each one starts. The shader has the same numbers. */
val falseColorKey get() = listOf(
    Color(0xFF7A3FC4) to tr("black"),
    Color(0xFF2E6BE0) to tr("−6 to −4"),
    Color(0xFF55B84F) to tr("gray"),
    Color(0xFFF2A0B4) to "+1",
    Color(0xFFF5D938) to tr("1 stop left"),
    Color(0xFFE5342B) to tr("clipped"),
)

private const val SOURCE = """
uniform shader picture;
uniform shader lut;
uniform float lutSize;
uniform float curve;
uniform float falseColor;
uniform float zebra;
uniform float peaking;
uniform float3 peakingColor;

float luma(float3 c) { return dot(c, float3(0.2126, 0.7152, 0.0722)); }

float lumaAt(float2 at) { return luma(float3(picture.eval(at).rgb)); }

float3 slice(float2 redGreen, float blue) {
    return float3(lut.eval(float2(redGreen.x * (lutSize - 1.0) + 0.5 + blue * lutSize, redGreen.y * (lutSize - 1.0) + 0.5)).rgb);
}

float3 withLut(float3 c) {
    float blue = c.b * (lutSize - 1.0);
    float low = min(floor(blue), lutSize - 2.0);
    return mix(slice(c.rg, low), slice(c.rg, low + 1.0), blue - low);
}

// Light, where gray is 0.18
float light(float signal) {
    if (curve > 1.5) {
        float hlg = signal <= 0.5 ? signal * signal / 3.0 : (exp((signal - 0.55991) / 0.17883) + 0.28467) / 12.0;
        return hlg * 3.74;
    }
    if (curve > 0.5) {
        float code = signal * 1023.0;
        return code < 452.0 ? pow(code / 650.0, 3.0) - 0.0075 : exp((code - 619.0) / 150.0);
    }
    return signal < 0.081 ? signal / 4.5 : pow((signal + 0.099) / 1.099, 1.0 / 0.45);
}

float3 falseColors(float signal) {
    float stops = log2(max(light(signal), 0.0001) / 0.18);
    float room = log2(light(1.0) / 0.18) - stops;
    if (signal > 0.975) return float3(0.898, 0.204, 0.169);
    if (stops < -6.0) return float3(0.478, 0.247, 0.769);
    if (stops < -4.0) return float3(0.180, 0.420, 0.878);
    if (abs(stops) < 0.3) return float3(0.333, 0.722, 0.310);
    if (abs(stops - 1.0) < 0.3) return float3(0.949, 0.627, 0.706);
    if (room < 1.0) return float3(0.961, 0.851, 0.220);
    return float3(signal);
}

half4 main(float2 at) {
    float3 signal = float3(picture.eval(at).rgb);
    float level = luma(signal);
    float3 c = lutSize > 0.5 ? withLut(signal) : signal;
    if (falseColor > 0.5) c = falseColors(level);
    if (zebra > 0.0 && level >= zebra) c = mod(at.x + at.y, 14.0) < 7.0 ? float3(0.0) : float3(1.0);
    if (peaking > 0.0) {
        float across = lumaAt(at + float2(1.0, 0.0)) - lumaAt(at - float2(1.0, 0.0));
        float down = lumaAt(at + float2(0.0, 1.0)) - lumaAt(at - float2(0.0, 1.0));
        // N-Log has less than half of the contrast
        float edge = (abs(across) + abs(down)) * (curve > 0.5 ? 2.0 : 1.0);
        c = mix(c, peakingColor, smoothstep(peaking * 0.8, peaking * 1.2, edge));
    }
    return half4(half3(c), 1.0);
}
"""
