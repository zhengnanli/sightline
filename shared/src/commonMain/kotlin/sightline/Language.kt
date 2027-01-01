package sightline

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.intl.LocaleList
import sightline.camera.CameraMessage
import sightline.camera.fill
import sightline.resources.Res

/** The languages of the app, by their own names. All but English have a file in composeResources/files/languages. See docs/languages.md. */
val languages = mapOf("en" to "English", "zh" to "简体中文", "es" to "Español", "nb" to "Norsk", "nl" to "Nederlands")

/** The code of the language in use, and its words by the English ones. The screens draw again when it changes. */
class Language(val code: String, private val words: Map<String, String>) {
    /** Null without a translation. With a [maker], its own word goes first. */
    fun find(text: String, maker: String? = null) = maker?.let { words[it + MAKER + text] } ?: words[text]
}

var language by mutableStateOf(Language("en", emptyMap()))
    private set

/** The brand of the camera in use, because the makers have different words for the same setting. */
var maker by mutableStateOf<String?>(null)

/** Loads the words of a language. Null follows the system. */
suspend fun speak(choice: String?) {
    val code = choice?.takeIf { it in languages } ?: LocaleList.current.firstNotNullOfOrNull(::match) ?: "en"
    if (code == language.code) return
    language = Language(code, if (code == "en") emptyMap() else readWords(Res.readBytes("files/languages/$code.po").decodeToString()))
}

/** Norwegian has three codes, and the app has one kind of it. */
private fun match(locale: Locale): String? {
    val code = if (locale.language in setOf("no", "nn")) "nb" else locale.language
    return listOf("$code-${locale.script}", "$code-${locale.region}", code).find { it in languages }
}

/** The text in the language of the user, with the values in the places %1, %2 and so on. */
fun tr(text: String, vararg values: Any) = fill(language.find(text) ?: text, *values.map { it.toString() }.toTypedArray())

fun tr(message: CameraMessage) = tr(message.text, *message.values.map(::label).toTypedArray())

fun tr(items: List<String>) = items.reduce { all, next -> tr("%1 and %2", all, next) }

/**
 * A label that a driver made, also one out of several words, like "RAW + JPEG Fine" or "Custom 3". The name that a user gave to
 * something has words that no file knows, and stays as it is. The words of the [maker] go first.
 */
fun label(text: String, maker: String? = sightline.maker): String {
    language.find(text, maker)?.let { return it }
    val parts = text.split(' ')
    val said = mutableListOf<String>()
    var at = 0
    while (at < parts.size) {
        val end = (parts.size downTo at + 1).find { language.find(parts.subList(at, it).joinToString(" "), maker) != null }
        if (end == null && WORD in parts[at]) return text
        said += if (end == null) parts[at] else language.find(parts.subList(at, end).joinToString(" "), maker)!!
        at = end ?: (at + 1)
    }
    return said.joinToString(" ")
}

private val WORD = Regex("[A-Za-z][a-z]")

/** Between a maker and a word of its own. */
private const val MAKER = '\u0004'

/** Reads a .po file of gettext: blocks with an empty line between them. */
internal fun readWords(file: String): Map<String, String> = buildMap {
    for (block in file.replace("\r\n", "\n").split(Regex("\n\\s*\n"))) {
        val entry = mutableMapOf<String, String>()
        var key = ""
        for (line in block.lines()) {
            if (line.startsWith("#") || '"' !in line) continue
            line.substringBefore('"').trim().let { if (it.isNotEmpty()) key = it }
            entry[key] = entry[key].orEmpty() + line.substringAfter('"').substringBeforeLast('"').replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\")
        }
        val text = entry["msgid"].orEmpty()
        val word = entry["msgstr"].orEmpty()
        if (text.isNotEmpty() && word.isNotEmpty() && !block.contains("#, fuzzy")) put(entry["msgctxt"]?.let { it + MAKER + text } ?: text, word)
    }
}
