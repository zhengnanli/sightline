package sightline.picture

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode

actual class PictureProgram actual constructor(source: String) {
    private val builder = RuntimeShaderBuilder(RuntimeEffect.makeForShader(source))

    actual fun number(name: String, vararg values: Float) = when (values.size) {
        1 -> builder.uniform(name, values[0])
        2 -> builder.uniform(name, values[0], values[1])
        3 -> builder.uniform(name, values[0], values[1], values[2])
        else -> builder.uniform(name, values[0], values[1], values[2], values[3])
    }

    actual fun picture(name: String, picture: ImageBitmap) {
        val image = Image.makeFromBitmap(picture.asSkiaBitmap())
        builder.child(name, image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR))
    }

    actual fun table(name: String, table: ImageBitmap) = picture(name, table)

    actual fun shader(): Shader = builder.makeShader().asComposeShader()
}

actual fun jpegOf(picture: ImageBitmap): ByteArray = Image.makeFromBitmap(picture.asSkiaBitmap()).encodeToData(EncodedImageFormat.JPEG, 95)!!.bytes

actual fun bitmapOf(pixels: IntArray, width: Int, height: Int): ImageBitmap {
    val bytes = ByteArray(4 * pixels.size) { (pixels[it / 4] shr 8 * (it % 4)).toByte() } // blue, green, red, alpha
    val bitmap = Bitmap()
    bitmap.allocPixels(ImageInfo.makeN32(width, height, ColorAlphaType.UNPREMUL).withColorType(org.jetbrains.skia.ColorType.BGRA_8888))
    bitmap.installPixels(bytes)
    return bitmap.asComposeImageBitmap()
}
