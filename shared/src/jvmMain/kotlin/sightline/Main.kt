package sightline

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.singleWindowApplication
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import sightline.ui.App

/** The app in a window, for the development. */
fun main() {
    FileKit.init(appId = "sightline")
    val model = Model(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    runBlocking { model.begin() }
    singleWindowApplication(WindowState(size = DpSize(915.dp, 412.dp)), title = "Sightline") { App(model) }
}
