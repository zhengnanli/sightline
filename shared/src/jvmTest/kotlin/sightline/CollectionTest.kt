package sightline

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.name
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sightline.camera.Setting
import sightline.nikon.Nikon
import sightline.ui.App

/** The recipes that come with the app, and the page without a camera. */
class CollectionTest : Screens() {
    private val files = File(System.getProperty("root"), "shared/src/commonMain/composeResources/files/recipes")

    /** Also a check for the recipes that others send. */
    @Test
    fun eachRecipeOfTheCollectionIsInTheListAndWorks() = runBlocking<Unit> {
        val list = Json.parseToJsonElement(File(files, "index.json").readText()).jsonArray.map { it.jsonObject.mapValues { (_, text) -> text.jsonPrimitive.content } }
        assertEquals(files.list()!!.toSet() - "index.json", list.map { it["file"]!! }.toSet())
        for (entry in list) assertEquals(setOf("file", "group", "by", "about"), entry.filterValues { it.isNotBlank() }.keys, entry["file"])
        val recipes = list.map { Nikon.recipe(File(files, it["file"]!!).readBytes()) }
        assertEquals(list.size, recipes.map { it.name }.distinct().size, "two have the same name")
        for (recipe in recipes) assertEquals(recipe, Nikon.recipe(Nikon.file(recipe)), recipe.name)
    }

    /** The user chooses what the recipes show their colors on. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun onTheLivePictureOrOnAPhoto() = Fake("--photo").use { fake ->
        val model = model()
        model.connectTo("127.0.0.1:${fake.port}")
        val camera = runBlocking { model.connected() }
        runDesktopComposeUiTest(480, 1040, testTimeout = 40.seconds) {
            mainClock.autoAdvance = false
            setContent { App(model) }
            val live = hasContentDescription("Show the recipes on the live picture")
            val split = hasContentDescription("simulated on the right", substring = true)
            tap("Recipes")
            tap("Tokyo Summer")
            waitFor { onAllNodes(split).fetchSemanticsNodes().isNotEmpty() && camera.frame.value != null }
            repeat(30) { mainClock.advanceTimeByFrame(); Thread.sleep(20) }
            shot("recipes-live-tall")
            press("Show the recipes on the photo Heron")
            repeat(30) { mainClock.advanceTimeByFrame(); Thread.sleep(20) }
            onNode(split).performTouchInput { swipe(center, percentOffset(0.2f, 0.5f), 200) }
            shot("recipes-stock-tall")

            // Black and white hides the colors, so the live picture is no help
            runBlocking { camera.set(Setting.PictureControl, camera.state.value.settings.getValue(Setting.PictureControl).choices.first { it.label == "Monochrome" }) }
            waitFor { camera.state.value.look?.canGoBack == false }
            onNode(live).performClick()
            waitFor { model.note.value?.text?.startsWith("The live picture shows") == true }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aRecipeGoesToOthersWithoutACamera() {
        val shared = mutableListOf<PlatformFile>()
        val model = model { shared += it }
        model.screen.value = Screen.Recipes
        runDesktopComposeUiTest(480, 1040, testTimeout = 30.seconds) {
            mainClock.autoAdvance = false
            setContent { App(model) }
            waitFor { model.collection.value.isNotEmpty() }
            waitFor { onAllNodes(hasText("Haru Air")).fetchSemanticsNodes().isNotEmpty() }
            repeat(20) { mainClock.advanceTimeByFrame(); Thread.sleep(20) }
            shot("collection-tall")
            tap("Sakura Haze")
            press("Share")
            waitFor { shared.isNotEmpty() }
            assertEquals("Sakura Haze.NP3", shared.single().name)
            assertEquals(File(files, "sakura-haze.NP3").readBytes().toList(), File(shared.single().toString()).readBytes().toList(), "the same file comes out")
            repeat(20) { mainClock.advanceTimeByFrame(); Thread.sleep(20) }
            shot("collection-chosen-tall")
            repeat(12) {
                onNode(hasContentDescription("The recipes")).performTouchInput { swipeUp() }
                repeat(30) { mainClock.advanceTimeByFrame() }
            }
            assertEquals(1, onAllNodes(hasText("Look for new recipes")).fetchSemanticsNodes().size)
            shot("collection-end-tall")
        }
    }
}
