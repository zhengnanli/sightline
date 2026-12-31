package sightline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import io.github.vinceglb.filekit.PlatformFile
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.allocPointerTo
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.Photos.PHAccessLevelAddOnly
import platform.Photos.PHAssetCreationRequest
import platform.Photos.PHAssetResourceTypePhoto
import platform.Photos.PHAssetResourceTypeVideo
import platform.Photos.PHAuthorizationStatusAuthorized
import platform.Photos.PHPhotoLibrary
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.darwin.inet_ntop
import platform.posix.AF_INET
import platform.posix.INET_ADDRSTRLEN
import platform.posix.sockaddr_in
import sightline.camera.CameraMessage

/** en is Wi-Fi, bridge is the hotspot of the iPhone. The others are mobile data and tunnels. */
@OptIn(ExperimentalForeignApi::class)
actual fun localAddresses(): List<String> = memScoped {
    val first = allocPointerTo<ifaddrs>()
    if (getifaddrs(first.ptr) != 0) return emptyList()
    val found = generateSequence(first.value) { it.pointed.ifa_next }.mapNotNull { entry ->
        val name = entry.pointed.ifa_name?.toKString().orEmpty()
        val address = entry.pointed.ifa_addr ?: return@mapNotNull null
        if (address.pointed.sa_family.toInt() != AF_INET || !name.startsWith("en") && !name.startsWith("bridge")) return@mapNotNull null
        val text = allocArray<ByteVar>(INET_ADDRSTRLEN)
        inet_ntop(AF_INET, address.reinterpret<sockaddr_in>().pointed.sin_addr.ptr, text, INET_ADDRSTRLEN.toUInt())?.toKString()
    }.toList()
    freeifaddrs(first.value)
    found
}

/** iOS sends to the local network over Wi-Fi by itself. */
actual fun useCameraNetwork() {}

/** Adds the file itself. A UIImage would lose the data of the camera, and all of a RAW file. */
actual suspend fun saveToPhotos(file: PlatformFile) {
    val allowed = suspendCancellableCoroutine { waiting ->
        PHPhotoLibrary.requestAuthorizationForAccessLevel(PHAccessLevelAddOnly) { waiting.resume(it) }
    }
    if (allowed != PHAuthorizationStatusAuthorized) throw CameraMessage("Allow Sightline to add photos in the settings of the iPhone")
    add(file)
}

private suspend fun add(file: PlatformFile): Unit = suspendCancellableCoroutine { waiting ->
    val video = file.nsUrl.pathExtension?.uppercase() in setOf("MOV", "MP4")
    PHPhotoLibrary.sharedPhotoLibrary().performChanges(
        changeBlock = {
            PHAssetCreationRequest.creationRequestForAsset().addResourceWithType(
                if (video) PHAssetResourceTypeVideo else PHAssetResourceTypePhoto, fileURL = file.nsUrl, options = null,
            )
        },
        completionHandler = { done, error ->
            if (done) waiting.resume(Unit) else waiting.resumeWithException(Exception(error?.localizedDescription))
        },
    )
}

actual fun shareFile(file: PlatformFile) {
    val sheet = UIActivityViewController(listOf(NSURL.fileURLWithPath(file.toString())), null)
    UIApplication.sharedApplication.keyWindow?.rootViewController?.presentViewController(sheet, true, null)
}

@OptIn(ExperimentalForeignApi::class)
actual suspend fun download(url: String): ByteArray = withContext(Dispatchers.IO) {
    val data = NSURL.URLWithString(url)?.let { NSData.dataWithContentsOfURL(it) } ?: throw IOException("No answer from $url")
    data.bytes?.readBytes(minOf(data.length.toInt(), SMALL)) ?: ByteArray(0)
}

@Composable
actual fun KeepScreenOn() = DisposableEffect(Unit) {
    UIApplication.sharedApplication.idleTimerDisabled = true
    onDispose { UIApplication.sharedApplication.idleTimerDisabled = false }
}

@Composable
actual fun OnBack(run: () -> Unit) {}

@Composable
actual fun rememberCameraLocation(): CameraLocationControl? = null

/** Not made yet. The photos of an iPhone need another way than those of Android. */
actual fun phoneAlbum(): PhoneAlbum? = null
