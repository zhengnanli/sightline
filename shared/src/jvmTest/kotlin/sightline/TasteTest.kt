package sightline

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.ImageBitmap
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.decodeToImageBitmap
import sightline.camera.Recipe
import sightline.camera.Taste
import sightline.nikon.Nikon
import sightline.picture.draw

class TasteTest {
    init {
        ImageComposeScene(1, 1) {}.close() // it brings the graphics
    }

    private val files = File(System.getProperty("root"), "shared/src/commonMain/composeResources/files")
    private val photo = File(files, "stock/ibis.jpg").readBytes().decodeToImageBitmap()
    private fun recipe(name: String): Recipe = runBlocking { Nikon.recipe(File(files, "recipes/$name.NP3").readBytes()) }
    private fun levels(look: Taste, shown: Taste? = null, from: ImageBitmap = photo) =
        look.draw(from, 240, shown).let { small -> IntArray(small.width * small.height).also(small::readPixels) }.flatMap { listOf(it shr 16 and 0xFF, it shr 8 and 0xFF, it and 0xFF) }

    private fun apart(one: List<Int>, other: List<Int>) = one.indices.sumOf { abs(one[it] - other[it]) } / one.size.toDouble()

    @Test
    fun aPlainLookChangesNothing() {
        assertTrue(apart(levels(Taste()), levels(Taste(), Taste())) < 1.0)
    }

    /** The live picture of a camera has a look already. The next one replaces it, and does not come on top. */
    @Test
    fun theLookOfTheCameraGoesOffFirst() {
        val used = recipe("sakura-haze").taste
        val next = recipe("slide-projector").taste
        val wanted = levels(next)
        val shown = used.draw(photo, 960)
        val onTop = apart(levels(next, null, shown), wanted)
        val replaced = apart(levels(next, used, shown), wanted)
        println("mean difference in 255ths: on top $onTop, replaced $replaced")
        assertTrue(replaced < onTop / 4, "$replaced and $onTop")
        assertEquals(false, recipe("storm-front").taste.canGoBack)
    }
}
