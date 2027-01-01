package sightline

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ArchitectureTest {
    /** Gradle keeps the drivers away from the app and from each other. The other way round, only this test does. */
    @Test
    fun theAppNamesABrandInTwoPlacesOnly() {
        val brand = Regex("sightline\\.(${File(System.getProperty("root"), "brands").listFiles()!!.filter { it.isDirectory && it.name != "build" }.joinToString("|") { it.name }})\\b")
        val files = File(System.getProperty("root"), "shared/src").walk().filter { it.extension == "kt" && "Test" !in it.path && brand.containsMatchIn(it.readText()) }
        assertEquals(setOf("Brands.kt", "LocationService.kt"), files.map { it.name }.toSet())
    }
}
