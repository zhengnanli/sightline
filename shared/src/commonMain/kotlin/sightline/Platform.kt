package sightline

import androidx.compose.runtime.Composable
import io.github.vinceglb.filekit.PlatformFile

/** The addresses of this device in its networks (IPv4). */
expect fun localAddresses(): List<String>

/** A phone may prefer mobile data to the Wi-Fi of a camera, which has no internet. */
expect fun useCameraNetwork()

/** Puts the file, as the camera wrote it, into the photos of the phone. Throws if they do not take it. */
expect suspend fun saveToPhotos(file: PlatformFile)

/** Hands the file to another app. */
expect suspend fun shareFile(file: PlatformFile)

/** A small file from the internet. Throws an IOException. */
expect suspend fun download(url: String): ByteArray

/** What [download] takes at most. */
internal const val SMALL = 1 shl 18

@Composable
expect fun KeepScreenOn()

/** Lets the clock and the questions of the system fit to the app. Null follows the setting of the system. By [night], the white clock goes away. */
@Composable
expect fun SystemParts(dark: Boolean?, night: Boolean)

/** The back gesture of Android. An iPhone has none for the whole system. */
@Composable
expect fun OnBack(run: () -> Unit)

/** Whether the phone serves as the GPS of a camera, the camera that knows it, and what goes on. */
class CameraLocation(val on: Boolean, val camera: String?, val what: () -> String)

class CameraLocationControl(val now: CameraLocation, val turn: (Boolean) -> Unit, val pair: () -> Unit)

/** Null where it does not work. The iPhone lets no app start the pairing that a camera wants. */
@Composable
expect fun rememberCameraLocation(): CameraLocationControl?
