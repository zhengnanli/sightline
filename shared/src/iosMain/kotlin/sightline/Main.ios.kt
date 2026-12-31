package sightline

import androidx.compose.ui.window.ComposeUIViewController
import kotlin.time.Duration.Companion.seconds
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIBackgroundTaskInvalid
import platform.UIKit.UIViewController
import platform.posix.SIGPIPE
import platform.posix.SIG_IGN
import platform.posix.signal
import sightline.ui.App

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

@OptIn(ExperimentalForeignApi::class)
private val model by lazy {
    signal(SIGPIPE, SIG_IGN) // a camera that ends the link would end the app, too: Ktor ignores the signal only for servers
    Model(scope).also {
        runBlocking { it.begin() }
        NSNotificationCenter.defaultCenter.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, null) { _ -> finish(it) }
    }
}

/** iOS stops an app soon after the user leaves it. This asks for about half a minute, to end the live picture and to copy what waits. */
private fun finish(model: Model) {
    val app = UIApplication.sharedApplication
    var task = UIBackgroundTaskInvalid
    val end = {
        app.endBackgroundTask(task)
        task = UIBackgroundTaskInvalid
    }
    task = app.beginBackgroundTaskWithExpirationHandler(end)
    scope.launch {
        delay(3.seconds)
        model.queue.first { it.isEmpty() }
        end()
    }
}

/** The whole app, for iosApp/App/App.swift. */
fun screens(): UIViewController = ComposeUIViewController { App(model) }
