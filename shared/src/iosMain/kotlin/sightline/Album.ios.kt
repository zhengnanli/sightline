package sightline

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.cacheDir
import io.github.vinceglb.filekit.dialogs.shareFile
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.path
import io.github.vinceglb.filekit.size
import io.github.vinceglb.filekit.write
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.play
import platform.AVKit.AVPlayerViewController
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGColorSpaceCreateWithName
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextScaleCTM
import platform.CoreGraphics.CGContextTranslateCTM
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.CoreGraphics.kCGColorSpaceSRGB
import platform.Foundation.NSData
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSLocale
import platform.Foundation.NSUserDefaults
import platform.Photos.PHAccessLevel
import platform.Photos.PHAccessLevelAddOnly
import platform.Photos.PHAccessLevelReadWrite
import platform.Photos.PHAsset
import platform.Photos.PHAssetChangeRequest
import platform.Photos.PHAssetCreationRequest
import platform.Photos.PHAssetResource
import platform.Photos.PHAssetResourceCreationOptions
import platform.Photos.PHAssetResourceManager
import platform.Photos.PHAssetResourceRequestOptions
import platform.Photos.PHAssetResourceTypePhoto
import platform.Photos.PHAssetResourceTypeVideo
import platform.Photos.PHAuthorizationStatus
import platform.Photos.PHAuthorizationStatusAuthorized
import platform.Photos.PHAuthorizationStatusLimited
import platform.Photos.PHImageContentModeAspectFit
import platform.Photos.PHImageManager
import platform.Photos.PHImageManagerMaximumSize
import platform.Photos.PHImageRequestOptions
import platform.Photos.PHImageRequestOptionsDeliveryModeHighQualityFormat
import platform.Photos.PHPhotoLibrary
import platform.Photos.PHPhotosErrorUserCancelled
import platform.Photos.PHVideoRequestOptions
import platform.UIKit.UIApplication
import platform.UIKit.UIGraphicsPopContext
import platform.UIKit.UIGraphicsPushContext
import platform.UIKit.UIImage
import sightline.camera.CameraFile
import sightline.camera.CameraMessage
import sightline.camera.Detail

actual fun phoneAlbum(): PhoneAlbum? = IosAlbum

/** Moves the file itself. A UIImage would lose the data of the camera, and all of a RAW file. */
actual suspend fun saveToPhotos(file: PlatformFile) = IosAlbum.take(file)

/** A file that the app put into the photos. */
@Serializable
private class Own(val name: String, val size: Long)

/** iOS does not tell an app which photos came from it, so the app writes down what iOS calls them. */
@OptIn(ExperimentalForeignApi::class)
private object IosAlbum : PhoneAlbum {
    override val files = MutableStateFlow(emptyList<CameraFile>())
    private val own = MutableStateFlow(
        NSUserDefaults.standardUserDefaults.stringForKey(KEY)?.let { runCatching { Json.decodeFromString<Map<String, Own>>(it) }.getOrNull() }.orEmpty(),
    )
    private val photos get() = PHPhotoLibrary.sharedPhotoLibrary()

    private fun remember(how: (Map<String, Own>) -> Map<String, Own>) {
        own.update(how)
        NSUserDefaults.standardUserDefaults.setObject(Json.encodeToString(own.value), KEY)
    }

    /** The app has numbers for files, and iOS has long names. */
    private fun number(identifier: String) = identifier.fold(7L) { sum, char -> 31 * sum + char.code }
    private fun identifier(file: CameraFile) =
        own.value.keys.find { number(it) == file.id } ?: throw CameraMessage("%1 is not on the phone", file.name)

    private fun asset(file: CameraFile) = PHAsset.fetchAssetsWithLocalIdentifiers(listOf(identifier(file)), null).firstObject as PHAsset?
        ?: throw CameraMessage("%1 is not on the phone", file.name)

    private fun PHAuthorizationStatus.isYes() = this == PHAuthorizationStatusAuthorized || this == PHAuthorizationStatusLimited

    private suspend fun ask(level: PHAccessLevel): Boolean = suspendCancellableCoroutine { waiting ->
        PHPhotoLibrary.requestAuthorizationForAccessLevel(level) { waiting.resume(it.isYes()) }
    }

    /** Null, or why the photos did not change. */
    private suspend fun change(what: () -> Unit): NSError? = suspendCancellableCoroutine { waiting ->
        photos.performChanges(what) { done, error -> waiting.resume(if (done) null else error ?: NSError.errorWithDomain("Photos", 0, null)) }
    }

    /** With the right to see photos, the gallery shows them again. The right to add them is enough to copy. */
    suspend fun take(file: PlatformFile) {
        if (!ask(PHAccessLevelReadWrite) && !ask(PHAccessLevelAddOnly)) throw CameraMessage("Allow Sightline to add photos in the settings of the iPhone")
        val new = Own(file.name, file.size())
        val video = file.name.substringAfterLast('.').uppercase() in setOf("MOV", "MP4")
        var identifier: String? = null
        change {
            val request = PHAssetCreationRequest.creationRequestForAsset()
            request.addResourceWithType(
                if (video) PHAssetResourceTypeVideo else PHAssetResourceTypePhoto, fileURL = file.nsUrl,
                options = PHAssetResourceCreationOptions().apply { shouldMoveFile = true }, // a video may be larger than the room for a second copy
            )
            identifier = request.placeholderForCreatedAsset?.localIdentifier
        }?.let { throw CameraMessage(it.localizedDescription) }
        identifier?.let { id -> remember { it + (id to new) } }
    }

    override suspend fun read() = withContext(Dispatchers.IO) {
        if (own.value.isEmpty()) { // a look into the photos would make iOS ask for them, before there is a reason
            files.value = emptyList()
            return@withContext
        }
        if (!PHPhotoLibrary.authorizationStatusForAccessLevel(PHAccessLevelReadWrite).isYes()) {
            throw CameraMessage("Allow Sightline to see its photos in the settings of the iPhone")
        }
        val format = NSDateFormatter().apply {
            locale = NSLocale("en_US_POSIX")
            dateFormat = "yyyyMMdd'T'HHmmss"
        }
        val found = PHAsset.fetchAssetsWithLocalIdentifiers(own.value.keys.toList(), null)
        files.value = List(found.count.toInt()) { found.objectAtIndex(it.toULong()) as PHAsset }.mapNotNull { asset ->
            val name = own.value[asset.localIdentifier]?.name ?: return@mapNotNull null
            CameraFile(number(asset.localIdentifier), name, asset.creationDate?.let(format::stringFromDate).orEmpty())
        }.sortedWith(compareByDescending<CameraFile> { it.date }.thenBy { it.name })
    }

    override suspend fun size(file: CameraFile) = own.value.getValue(identifier(file)).size

    override suspend fun preview(file: CameraFile, detail: Detail): ImageBitmap = withContext(Dispatchers.Default) {
        val size = when (detail) {
            Detail.Small -> CGSizeMake(512.0, 512.0)
            Detail.Screen -> CGSizeMake(2560.0, 2560.0)
            Detail.Full -> PHImageManagerMaximumSize.readValue()
        }
        val options = PHImageRequestOptions().apply {
            deliveryMode = PHImageRequestOptionsDeliveryModeHighQualityFormat // one answer, and not a rough one first
            networkAccessAllowed = true // the photo may be in iCloud only
        }
        val manager = PHImageManager.defaultManager()
        val photo = suspendCancellableCoroutine<UIImage?> { waiting ->
            val request = manager.requestImageForAsset(asset(file), size, PHImageContentModeAspectFit, options) { photo, _ -> waiting.resume(photo) }
            waiting.invokeOnCancellation { manager.cancelImageRequest(request) }
        }
        photo?.upright() ?: throw CameraMessage("The iPhone shows no picture of %1", file.name)
    }

    /** UIKit turns the photo as its EXIF says, and changes its colors to sRGB. */
    private fun UIImage.upright(): ImageBitmap {
        val (width, height) = size.useContents { (width * scale).roundToInt() to (height * scale).roundToInt() }
        val pixels = ByteArray(4 * width * height)
        pixels.usePinned {
            val colors = CGColorSpaceCreateWithName(kCGColorSpaceSRGB)
            val context = CGBitmapContextCreate(
                it.addressOf(0), width.toULong(), height.toULong(), 8u, 4uL * width.toULong(), colors, CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value,
            )
            CGContextTranslateCTM(context, 0.0, height.toDouble()) // UIKit counts from above, and Core Graphics from below
            CGContextScaleCTM(context, 1.0, -1.0)
            UIGraphicsPushContext(context)
            drawInRect(CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()))
            UIGraphicsPopContext()
            CGContextRelease(context)
            CGColorSpaceRelease(colors)
        }
        val bitmap = Bitmap()
        bitmap.allocPixels(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
        bitmap.installPixels(pixels)
        return bitmap.asComposeImageBitmap()
    }

    /** The file as the camera wrote it. */
    private fun original(file: CameraFile) = PHAssetResource.assetResourcesForAsset(asset(file)).filterIsInstance<PHAssetResource>()
        .firstOrNull { it.type == PHAssetResourceTypePhoto || it.type == PHAssetResourceTypeVideo } ?: throw CameraMessage("%1 is not on the phone", file.name)

    private val fromCloud get() = PHAssetResourceRequestOptions().apply { networkAccessAllowed = true }

    /** Stops after [enough] bytes. */
    private suspend fun start(file: CameraFile, enough: Long): ByteArray {
        val all = Buffer()
        val done = CompletableDeferred<NSError?>()
        val manager = PHAssetResourceManager.defaultManager()
        val request = manager.requestDataForAssetResource(original(file), fromCloud, dataReceivedHandler = { part ->
            if (all.size < enough) part?.let { all.write(it.toBytes()) }
            if (all.size >= enough) done.complete(null)
        }, completionHandler = { done.complete(it) })
        try {
            done.await()?.let { throw CameraMessage("The iPhone did not read %1: %2", file.name, it.localizedDescription) }
        } finally {
            manager.cancelDataRequest(request)
        }
        return all.readByteArray()
    }

    override suspend fun focusOf(file: CameraFile) = if (file.video) null else withContext(Dispatchers.IO) { focusIn(start(file, 1L shl 17)) }

    override suspend fun bytes(file: CameraFile) = withContext(Dispatchers.IO) { start(file, Long.MAX_VALUE) }

    override suspend fun add(name: String, jpeg: ByteArray) {
        val file = FileKit.cacheDir / name
        withContext(Dispatchers.IO) { file.write(jpeg) }
        take(file)
        read()
    }

    /** iOS asks the user, too, and keeps the files for 30 days. */
    override suspend fun delete(files: List<CameraFile>) {
        val identifiers = files.map(::identifier)
        val assets = PHAsset.fetchAssetsWithLocalIdentifiers(identifiers, null)
        val error = change { PHAssetChangeRequest.deleteAssets(assets) }
        if (error?.code == PHPhotosErrorUserCancelled) return
        if (error != null) throw CameraMessage("The iPhone did not delete it: %1", error.localizedDescription)
        remember { it - identifiers.toSet() }
        this.files.update { it - files.toSet() }
    }

    /** Other apps get copies of the files. They stay until the next time, because an app may read them late. */
    override suspend fun share(files: List<CameraFile>) {
        val folder = FileKit.cacheDir / "share"
        val copies = withContext(Dispatchers.IO) {
            NSFileManager.defaultManager.removeItemAtPath(folder.path, null)
            files.map { file ->
                val place = folder / file.id.toString() // two photos may have one name
                NSFileManager.defaultManager.createDirectoryAtPath(place.path, true, null, null)
                val copy = place / file.name
                val error = suspendCancellableCoroutine<NSError?> { waiting ->
                    PHAssetResourceManager.defaultManager().writeDataForAssetResource(original(file), copy.nsUrl, fromCloud) { waiting.resume(it) }
                }
                if (error != null) throw CameraMessage("The iPhone did not read %1: %2", file.name, error.localizedDescription)
                copy
            }
        }
        FileKit.shareFile(copies)
    }

    override suspend fun play(file: CameraFile) {
        val options = PHVideoRequestOptions().apply { networkAccessAllowed = true }
        val video = suspendCancellableCoroutine<AVPlayerItem?> { waiting ->
            PHImageManager.defaultManager().requestPlayerItemForVideo(asset(file), options) { item, _ -> waiting.resume(item) }
        } ?: throw CameraMessage("The iPhone cannot play %1", file.name)
        val screen = AVPlayerViewController().apply { player = AVPlayer(playerItem = video) }
        UIApplication.sharedApplication.keyWindow?.rootViewController?.presentViewController(screen, true) { screen.player?.play() }
    }

    private const val KEY = "own photos"
}

@OptIn(ExperimentalForeignApi::class)
internal fun NSData.toBytes(most: Int = Int.MAX_VALUE): ByteArray = bytes?.readBytes(minOf(length, most.toULong()).toInt()) ?: ByteArray(0)
