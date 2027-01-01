package sightline

import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import sightline.camera.CameraFile
import sightline.camera.CameraMessage
import sightline.camera.Detail

actual fun phoneAlbum(): PhoneAlbum? = AndroidAlbum()

/** Android lets an app see and change the photos that it put there itself, without asking the user. */
private class AndroidAlbum : PhoneAlbum {
    override val files = MutableStateFlow(emptyList<CameraFile>())
    private val context get() = FileKit.context
    private val resolver get() = context.contentResolver

    private fun uri(file: CameraFile): Uri = ContentUris.withAppendedId(
        if (file.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, file.id,
    )

    override suspend fun read() = withContext(Dispatchers.IO) {
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_ADDED)
        val format = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss").withZone(ZoneId.systemDefault())
        val own = "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?"
        files.value = resolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), columns, own, arrayOf(context.packageName), null)?.use { row ->
            generateSequence { if (row.moveToNext()) row else null }.map {
                val time = row.getLong(2).takeIf { it > 0 } ?: (row.getLong(3) * 1000)
                CameraFile(row.getLong(0), row.getString(1), format.format(Instant.ofEpochMilli(time)))
            }.sortedWith(compareByDescending<CameraFile> { it.date }.thenBy { it.name }).toList()
        }.orEmpty()
    }

    override suspend fun size(file: CameraFile): Long = withContext(Dispatchers.IO) {
        resolver.openAssetFileDescriptor(uri(file), "r")?.use { it.length } ?: 0
    }

    override suspend fun preview(file: CameraFile, detail: Detail): ImageBitmap = withContext(Dispatchers.IO) {
        if (file.video || detail == Detail.Small) resolver.loadThumbnail(uri(file), if (detail == Detail.Small) Size(512, 512) else Size(1920, 1920), null).asImageBitmap()
        else decode(file, if (detail == Detail.Full) Int.MAX_VALUE else 2560)
    }

    override suspend fun focusOf(file: CameraFile) = if (file.video) null else withContext(Dispatchers.IO) {
        focusIn(resolver.openInputStream(uri(file))?.use { it.readNBytes(1 shl 17) } ?: ByteArray(0))
    }

    private fun decode(file: CameraFile, longest: Int): ImageBitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri(file))) { decoder, info, _ ->
            val side = maxOf(info.size.width, info.size.height)
            if (side > longest) decoder.setTargetSize(info.size.width * longest / side, info.size.height * longest / side)
        }.asImageBitmap()

    override suspend fun bytes(file: CameraFile): ByteArray = withContext(Dispatchers.IO) {
        resolver.openInputStream(uri(file))?.use { it.readBytes() } ?: throw CameraMessage("%1 is not on the phone", file.name)
    }

    override suspend fun add(name: String, jpeg: ByteArray) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/Sightline")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw CameraMessage("The phone took no photo")
        resolver.openOutputStream(uri)!!.use { it.write(jpeg) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        read()
    }

    /** The phone keeps the file in its trash for 30 days. */
    override suspend fun delete(files: List<CameraFile>) = withContext(Dispatchers.IO) {
        for (file in files) {
            val done = resolver.update(uri(file), ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }, null, null)
            if (done == 0) throw CameraMessage("The phone did not delete %1", file.name)
            this@AndroidAlbum.files.update { it - file }
        }
    }

    override suspend fun share(files: List<CameraFile>) {
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType(if (files.all { it.video }) "video/*" else if (files.none { it.video }) "image/*" else "*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files.map(::uri))).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override suspend fun play(file: CameraFile) = context.startActivity(
        Intent(Intent.ACTION_VIEW).setDataAndType(uri(file), "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}
