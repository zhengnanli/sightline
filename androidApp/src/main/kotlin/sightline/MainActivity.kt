package sightline

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import sightline.ui.App

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        setContent { App(model) }
        resumeLocation(this, model.link)
        roomForThePicture(resources.configuration)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        roomForThePicture(newConfig)
    }

    /** No system bars while the phone lies on its side. */
    private fun roomForThePicture(configuration: Configuration) = window.insetsController?.run {
        systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) hide(WindowInsets.Type.systemBars())
        else show(WindowInsets.Type.systemBars())
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        /** It outlives the activity, and so does the link to the camera. */
        val model by lazy {
            Model(scope).also {
                runBlocking { it.begin() }
                scope.launch { makeRoomForTheLocation(it) }
            }
        }

        /** With the location on, the app goes on after the user leaves it. But the camera takes the location only when no app uses it. */
        suspend fun makeRoomForTheLocation(model: Model) {
            var left: String? = null // the camera that the app let go
            model.visible.collectLatest { visible ->
                if (visible) {
                    left?.let(model::connectTo)
                    left = null
                } else {
                    delay(1.minutes)
                    if (!LocationService.on) return@collectLatest
                    model.queue.first { it.isEmpty() }
                    left = (model.link.value as? Link.On)?.host ?: return@collectLatest
                    model.disconnect()
                }
            }
        }
    }
}
