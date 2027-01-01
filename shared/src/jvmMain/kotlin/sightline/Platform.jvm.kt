package sightline

import androidx.compose.runtime.Composable
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.saveImageToGallery
import io.github.vinceglb.filekit.saveVideoToGallery
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

actual fun localAddresses(): List<String> = NetworkInterface.getNetworkInterfaces().asSequence()
    .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
    .flatMap { it.inetAddresses.asSequence() }
    .filterIsInstance<Inet4Address>()
    .map { it.hostAddress }
    .toList()

actual fun useCameraNetwork() {}

actual suspend fun saveToPhotos(file: PlatformFile) {
    val video = file.toString().substringAfterLast('.').uppercase() in setOf("MOV", "MP4")
    (if (video) FileKit.saveVideoToGallery(file) else FileKit.saveImageToGallery(file)).getOrThrow()
}

/** A computer has no share sheet, so the file goes to the downloads. */
actual suspend fun shareFile(file: PlatformFile) {
    val from = File(file.toString())
    from.copyTo(File(System.getProperty("user.home"), "Downloads/${from.name}"), overwrite = true)
}

actual suspend fun download(url: String): ByteArray = withContext(Dispatchers.IO) {
    URI(url).toURL().openConnection().run {
        connectTimeout = 8000
        readTimeout = 8000
        getInputStream().use { it.readNBytes(SMALL) }
    }
}

@Composable
actual fun KeepScreenOn() {}

@Composable
actual fun SystemParts(dark: Boolean?, night: Boolean) {}

@Composable
actual fun OnBack(run: () -> Unit) {}

@Composable
actual fun rememberCameraLocation(): CameraLocationControl? = null

actual fun phoneAlbum(): PhoneAlbum? = null
