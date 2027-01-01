package sightline

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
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
import sightline.camera.Recipe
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

        // Each value that the user can change comes out of the file again
        for (recipe in recipes) for ((name, value) in Nikon.tuning(recipe)) for (choice in value.choices) {
            val new = Nikon.tune(recipe, mapOf(name to choice))
            val bends = "Own curve" in recipe.about && name in setOf("Contrast", "Brightness")
            if (!bends) assertEquals(choice, Nikon.tuning(new).getValue(name).current, "${recipe.name}: $name")
            assertEquals(new, Nikon.recipe(Nikon.file(new)), "${recipe.name}: $name ${choice.label}")
            if (name !in setOf("Contrast", "Brightness")) continue
            fun tones(recipe: Recipe) = List(256) { recipe.taste.change(0x010101 * it) shr 8 and 0xFF } // the green of each gray
            val (before, after) = tones(recipe) to tones(new)
            if ("Toning" !in recipe.about) assertEquals(after.sorted(), after, "${recipe.name}: $name ${choice.label} turns the tones around")
            val more = if (name == "Brightness") after[100] - before[100] else (after[200] - after[60]) - (before[200] - before[60])
            val was = value.choices.indexOf(value.current)
            assertEquals(value.choices.indexOf(choice).compareTo(was), more.compareTo(0), "${recipe.name}: $name ${choice.label} instead of ${value.current.label} gives $more")
        }
        assertEquals("My Summer", Nikon.rename(recipes.first(), "My Summer")?.name)
        for (name in listOf("", " ", "Été", "Twenty letters or so")) assertEquals(null, Nikon.rename(recipes.first(), name), name)
    }

    /** The preview follows the dial, and what comes out is a recipe of the user. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theUserAdjustsARecipe() {
        val model = model()
        model.screen.value = Screen.Recipes
        window(480, 1040, 40.seconds) {
            mainClock.autoAdvance = false
            setContent { App(model) }
            waitFor { onAllNodes(hasText("Tokyo Summer")).fetchSemanticsNodes().isNotEmpty() }
            val own = { model.recipes.value.associate { it.name to Nikon.tuning(it).getValue("Saturation").current.label } }
            val save = { onAllNodes(hasText("Save")).onLast().performClick() }
            tap("Tokyo Summer")
            press("Adjust")
            repeat(30) { mainClock.advanceTimeByFrame(); Thread.sleep(20) }
            shot("adjust-before-tall")
            tap("Saturation")
            tap("+2")
            waitFor("turned") { onAllNodes(hasText("Save") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            repeat(40) { mainClock.advanceTimeByFrame(); Thread.sleep(20) }
            shot("adjust-tall")
            tap("Save")
            waitFor("name") { onAllNodes(hasText("Tokyo Summer 2")).fetchSemanticsNodes().isNotEmpty() }
            shot("adjust-save-tall")
            onNode(hasContentDescription("Name")).performTextReplacement("My Summer")
            repeat(5) { mainClock.advanceTimeByFrame() }
            save()
            waitFor("saved") { own().keys == setOf("My Summer") }
            assertEquals("+2", own()["My Summer"])

            // The same name again takes the place of the first one
            press("Adjust")
            tap("Saturation")
            tap("+1.5")
            waitFor("turned again") { onAllNodes(hasText("Save") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            repeat(40) { mainClock.advanceTimeByFrame(); Thread.sleep(20) }
            tap("Save")
            waitFor("name") { onAllNodes(hasText("My Summer 2")).fetchSemanticsNodes().isNotEmpty() }
            onNode(hasContentDescription("Name")).performTextReplacement("My Summer")
            tap("Replace My Summer")
            waitFor("replaced") { own() == mapOf("My Summer" to "+1.5") }
            shot("adjust-saved-tall")
        }
    }

    /** The user chooses what the recipes show their colors on. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun onTheLivePictureOrOnAPhoto() = Fake("--photo").use { fake ->
        val model = model()
        model.connectTo("127.0.0.1:${fake.port}")
        val camera = runBlocking { model.connected() }
        window(480, 1040, 40.seconds) {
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
            runBlocking { camera.set(Setting.Look, camera.state.value.settings.getValue(Setting.Look).choices.first { it.label == "Monochrome" }) }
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
        window(480, 1040, 30.seconds) {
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
