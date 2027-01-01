package sightline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.uikit.LocalUIViewController
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.shareFile
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.allocPointerTo
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.io.IOException
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLRequestUseProtocolCachePolicy
import platform.Foundation.NSURLSession
import platform.Foundation.NSUserDefaults
import platform.Foundation.dataTaskWithRequest
import platform.UIKit.UIApplication
import platform.UIKit.UIUserInterfaceStyle
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.darwin.inet_ntop
import platform.posix.AF_INET
import platform.posix.INET_ADDRSTRLEN
import platform.posix.sockaddr_in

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

actual suspend fun shareFile(file: PlatformFile) = FileKit.shareFile(file)

actual suspend fun download(url: String): ByteArray = suspendCancellableCoroutine { waiting ->
    val request = NSURLRequest(NSURL(string = url), NSURLRequestUseProtocolCachePolicy, 8.0)
    val task = NSURLSession.sharedSession.dataTaskWithRequest(request) { data, answer, error ->
        val code = (answer as? NSHTTPURLResponse)?.statusCode
        if (data != null && code == 200L) waiting.resume(data.toBytes(SMALL))
        else waiting.resumeWithException(IOException("$url: ${error?.localizedDescription ?: code}"))
    }
    waiting.invokeOnCancellation { task.cancel() }
    task.resume()
}

@Composable
actual fun KeepScreenOn() = DisposableEffect(Unit) {
    UIApplication.sharedApplication.idleTimerDisabled = true
    onDispose { UIApplication.sharedApplication.idleTimerDisabled = false }
}

@Composable
actual fun SystemParts(dark: Boolean?, night: Boolean) {
    LaunchedEffect(night) { NSUserDefaults.standardUserDefaults.setBool(night, "night") } // App.swift reads it
    val controller = LocalUIViewController.current
    LaunchedEffect(controller, dark) {
        while (controller.view.window == null) delay(20.milliseconds) // at the start, the screens are there before the window
        controller.view.window?.overrideUserInterfaceStyle = when (dark) {
            null -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
            true -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
            false -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
        }
    }
}

@Composable
actual fun OnBack(run: () -> Unit) {}

@Composable
actual fun rememberCameraLocation(): CameraLocationControl? = null
