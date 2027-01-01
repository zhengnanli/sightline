package sightline

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import sightline.ui.App

/** The whole app in each language. */
class LanguagesTest : Screens() {
    private val root = System.getProperty("root")

    @Test
    fun theFilesAreUpToDate() {
        val check = ProcessBuilder("python3", "-B", "$root/tools/languages.py", "check").redirectErrorStream(true).start()
        val said = check.inputStream.bufferedReader().readText()
        assertEquals(0, check.waitFor(), said)
    }

    @Test
    fun aMakerHasItsOwnWords() = runBlocking {
        speak("zh")
        maker = "Nikon"
        assertEquals("自然", label("Neutral"))
        maker = "Canon"
        assertEquals("中性", label("Neutral"))
        maker = null
        assertEquals("RAW + JPEG 精细", label("RAW + JPEG Fine"))
        assertEquals("自定义 3", label("Custom 3"))
        assertEquals("锐化 +1  ·  对比度 自动", label("Sharpening +1  ·  Contrast Auto"))
        assertEquals("My Neutral 2", label("My Neutral 2"), "the name that a user gave to a recipe")
        assertEquals("1/250", label("1/250"))
        assertEquals("相机更改了 锐化：+2", tr(sightline.camera.CameraMessage("The camera changed %1: %2", "Sharpening", "+2")))
        speak("en")
        assertEquals("Delete 3 files?", tr("Delete %1 files?", 3))
    }

    @Test
    fun chinese() = walk("zh")

    @Test
    fun spanish() = walk("es")

    @Test
    fun norwegian() = walk("nb")

    @Test
    fun dutch() = walk("nl")

    /** No screen shows an English text that has a translation. */
    @OptIn(ExperimentalTestApi::class)
    private fun walk(language: String) = Fake("--photo").use { fake ->
        code = language
        light = language in setOf("es", "nl") // each page in both colors, and no more walks
        val words = readWords(File(root, "shared/src/commonMain/composeResources/files/languages/$language.po").readText())
        fun forms(texts: Collection<String>) = texts.filter { Regex("[^\\W\\d_]{2}") in it.replace(Regex("%\\d"), "") }
            .map { text -> Regex(text.split(Regex("%\\d")).joinToString(".+") { Regex.escape(it) }) }
        val english = forms(words.filter { (text, word) -> text != word }.keys)
        val translated = forms(words.values)
        val model = model()
        window(1080, 2400, 90.seconds) {
            mainClock.autoAdvance = false
            setContent { CompositionLocalProvider(LocalDensity provides Density(2.625f)) { App(model) } }
            fun look(name: String) {
                shot("$name-$language")
                val shown = onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                }
                assertEquals(emptyList(), shown.filter { text -> english.any { it.matches(text) } && translated.none { it.matches(text) } }.distinct(), "$name in $language")
            }
            for (brand in listOf("Canon", "Sony", "Nikon")) {
                tap(brand)
                look("connect-${brand.lowercase()}")
            }
            model.connectTo("127.0.0.1:${fake.port}")
            val camera = runBlocking { model.connected() }
            waitFor { camera.frame.value != null }
            model.change { it.copy(tools = setOf(Tool.FalseColor, Tool.Zebra, Tool.Scope, Tool.FrameLines)) }
            look("view")
            for (screen in listOf(Screen.Control, Screen.Recipes, Screen.Gallery, Screen.Settings, Screen.Connect)) {
                model.screen.value = screen
                if (screen == Screen.Gallery) waitFor { onAllNodes(hasText("RAW", substring = true)).fetchSemanticsNodes().isNotEmpty() }
                repeat(20) { mainClock.advanceTimeByFrame(); Thread.sleep(20) }
                look(if (screen == Screen.Connect) "connected" else screen.name.lowercase())
            }
            model.screen.value = Screen.Settings
            val link = hasText(tr("Sightline on GitHub"))
            waitFor { onAllNodes(link).fetchSemanticsNodes().isNotEmpty() }
            repeat(4) {
                onRoot().performTouchInput { swipe(percentOffset(0.5f, 0.8f), percentOffset(0.5f, 0.1f), 200) } // not from the edge, where the tabs are
                repeat(20) { mainClock.advanceTimeByFrame() }
            }
            onNode(link).assertIsDisplayed()
            look("about")
            model.screen.value = Screen.Recipes
            tap("Haru Air")
            look("recipe")
            model.screen.value = Screen.Connect
            tap(tr("Forget this camera"))
            look("forget")
            tap(tr("Keep"))
            model.screen.value = Screen.Control
            tap(label("Picture Control"))
            look("menu")
        }
    }
}
