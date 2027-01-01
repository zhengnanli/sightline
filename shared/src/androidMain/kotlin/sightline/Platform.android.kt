package sightline

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.core.content.FileProvider
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.context
import io.github.vinceglb.filekit.saveImageToGallery
import io.github.vinceglb.filekit.saveVideoToGallery
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

actual fun localAddresses(): List<String> = NetworkInterface.getNetworkInterfaces().asSequence()
    .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.name.startsWith("rmnet") && !it.name.startsWith("ccmni") }
    .flatMap { it.inetAddresses.asSequence() }
    .filterIsInstance<Inet4Address>()
    .mapNotNull { it.hostAddress }
    .toList()

/** With a hotspot there is no Wi-Fi to join, and the usual routes lead to the camera. */
@SuppressLint("MissingPermission") // the manifest of the app has it
@Suppress("DEPRECATION") // the replacement cannot list the networks that are there already
actual fun useCameraNetwork() {
    val manager = FileKit.context.getSystemService(ConnectivityManager::class.java)
    val wifi = manager.allNetworks.find {
        manager.getNetworkCapabilities(it)?.run {
            hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } == true
    }
    manager.bindProcessToNetwork(wifi)
}

actual suspend fun saveToPhotos(file: PlatformFile) {
    val video = file.toString().substringAfterLast('.').uppercase() in setOf("MOV", "MP4")
    (if (video) FileKit.saveVideoToGallery(file) else FileKit.saveImageToGallery(file)).getOrThrow()
}

actual suspend fun shareFile(file: PlatformFile) {
    val context = FileKit.context
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", File(file.toString()))
    val send = Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

actual suspend fun download(url: String): ByteArray = withContext(Dispatchers.IO) {
    URI(url).toURL().openConnection().run {
        connectTimeout = 8000
        readTimeout = 8000
        getInputStream().use { it.readNBytes(SMALL) }
    }
}

@Composable
actual fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
actual fun SystemParts(dark: Boolean?, night: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val light = !(dark ?: isSystemInDarkTheme())
    LaunchedEffect(window, light) {
        val both = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (light) both else 0, both)
    }
    // There is more room for the picture, too, while the phone lies on its side
    val hidden = night || LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    LaunchedEffect(window, hidden) {
        window.insetsController?.run {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hidden) hide(WindowInsets.Type.systemBars()) else show(WindowInsets.Type.systemBars())
        }
    }
}

@Composable
actual fun OnBack(run: () -> Unit) = BackHandler(onBack = run)
