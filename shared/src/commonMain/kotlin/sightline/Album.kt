package sightline

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.jetbrains.compose.resources.decodeToImageBitmap
import sightline.camera.Camera
import sightline.camera.CameraFile
import sightline.camera.Detail
import sightline.camera.Embedded
import sightline.camera.FocusBox

/** Where the gallery finds files: on the cards of the camera, or among the photos of the phone. */
interface Album {
    val files: StateFlow<List<CameraFile>>

    /** Reads the list. */
    suspend fun read()
    suspend fun size(file: CameraFile): Long

    /** The photo, upright. */
    suspend fun preview(file: CameraFile, detail: Detail): ImageBitmap?
    suspend fun focusOf(file: CameraFile): FocusBox?

    /** All at once, because an iPhone asks the user each time. Files that stay are still in [files]. */
    suspend fun delete(files: List<CameraFile>)
}

class CardAlbum(private val model: Model, private val camera: Camera) : Album {
    override val files = model.files
    override suspend fun read() = model.readFiles(camera)
    override suspend fun size(file: CameraFile) = camera.size(file)
    override suspend fun preview(file: CameraFile, detail: Detail) = camera.preview(file, detail)?.run { jpeg.decodeToImageBitmap().turned(turns) }
    override suspend fun focusOf(file: CameraFile) = camera.focusOf(file)
    override suspend fun delete(files: List<CameraFile>) = files.forEach { file ->
        camera.delete(file)
        this.files.update { it - file }
    }
}

/** The files that the app put on the phone. They are in the photos of the phone, where other apps see them too. */
interface PhoneAlbum : Album {
    override val files: MutableStateFlow<List<CameraFile>>

    suspend fun bytes(file: CameraFile): ByteArray
    suspend fun add(name: String, jpeg: ByteArray)

    /** Hands the files to another app. */
    suspend fun share(files: List<CameraFile>)

    /** Shows a video in the player of the phone. */
    suspend fun play(file: CameraFile)
}

/** Null where the app cannot see its photos again. */
expect fun phoneAlbum(): PhoneAlbum?

/** Turns the picture clockwise by quarters. */
fun ImageBitmap.turned(quarters: Int): ImageBitmap {
    if (quarters == 0) return this
    val side = quarters % 2 == 1
    val new = ImageBitmap(if (side) height else width, if (side) width else height)
    Canvas(new).apply {
        translate(new.width / 2f, new.height / 2f)
        rotate(90f * quarters)
        drawImage(this@turned, Offset(-width / 2f, -height / 2f), Paint())
    }
    return new
}

/** The start of a photo of the camera, with all that it says about itself. */
suspend fun focusIn(start: ByteArray): FocusBox? =
    runCatching { Embedded { at, count -> start.copyOfRange(minOf(at, start.size.toLong()).toInt(), minOf(at + count, start.size.toLong()).toInt()) }.focus() }.getOrNull()
