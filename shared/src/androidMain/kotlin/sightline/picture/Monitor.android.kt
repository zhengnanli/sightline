package sightline.picture

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader.TileMode
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream

actual class PictureProgram actual constructor(source: String) {
    private val program = RuntimeShader(source)

    actual fun number(name: String, vararg values: Float) = program.setFloatUniform(name, values)

    actual fun picture(name: String, picture: ImageBitmap) = program.setInputShader(name, input(picture))

    actual fun table(name: String, table: ImageBitmap) = program.setInputBuffer(name, input(table))

    private fun input(picture: ImageBitmap) = BitmapShader(picture.asAndroidBitmap(), TileMode.CLAMP, TileMode.CLAMP)
        .apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }

    actual fun shader(): Shader = program
}

actual fun jpegOf(picture: ImageBitmap): ByteArray = ByteArrayOutputStream().also {
    val bitmap = picture.asAndroidBitmap()
    val readable = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
    readable.compress(Bitmap.CompressFormat.JPEG, 95, it)
}.toByteArray()

actual fun bitmapOf(pixels: IntArray, width: Int, height: Int): ImageBitmap =
    Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
