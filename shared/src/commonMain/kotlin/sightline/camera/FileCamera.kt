package sightline.camera

/** What the drivers of all brands do with a file, once they can read a part of it. */
internal abstract class FileCamera : Camera {
    protected abstract suspend fun part(file: CameraFile, at: Long, count: Int): ByteArray

    protected suspend fun whole(file: CameraFile, at: Long, size: Long): ByteArray {
        val all = ByteArray(size.toInt())
        var done = 0
        while (done < all.size) {
            val part = part(file, at + done, minOf(CHUNK.toInt(), all.size - done))
            if (part.isEmpty()) throw CameraMessage("The camera did not send all of ${file.name}")
            part.copyInto(all, done)
            done += part.size
        }
        return all
    }

    override suspend fun focusOf(file: CameraFile) = if (file.video) null else Embedded { at, count -> part(file, at, count) }.focus()

    override suspend fun marked(file: CameraFile) = !file.video && Embedded { at, count -> part(file, at, count) }.stars() > 0

    override suspend fun read(file: CameraFile, each: suspend (part: ByteArray, done: Float) -> Unit) {
        val size = size(file)
        var at = 0L
        while (at < size) {
            val part = part(file, at, minOf(CHUNK, size - at).toInt())
            if (part.isEmpty()) throw CameraMessage("The camera did not send all of ${file.name}")
            at += part.size
            each(part, at / size.toFloat())
        }
    }

    protected companion object { const val CHUNK = 1L shl 20 }
}
