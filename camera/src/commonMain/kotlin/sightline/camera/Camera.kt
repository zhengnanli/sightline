package sightline.camera

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlinx.coroutines.flow.StateFlow
import sightline.ptp.DeviceInfo
import sightline.ptp.PtpLink

/**
 * A camera of any brand. The screens know only this interface.
 *
 * To add a brand: write a [Brand], and a [Camera] on top of [PtpCamera], in a module of its own under brands. Then add the
 * brand to the list in the app.
 */
interface Camera {
    val name: String

    /** The name of the [Brand]. */
    val brand: String

    /** Null for a camera whose lettering nobody has drawn yet. */
    val plate: Plate? get() = null
    val firmware: String
    val state: StateFlow<CameraState>
    val frame: StateFlow<Frame?>

    /** Live view costs battery and the only link, so the app turns it off when nobody looks. */
    suspend fun liveView(on: Boolean)
    suspend fun quality(quality: LiveQuality)

    /** Without live view, the app then also asks the camera for nothing, so that the camera can go to standby by itself. */
    suspend fun rest(on: Boolean)

    /** The name that the brand has for a setting. */
    fun title(setting: Setting) = setting.title
    suspend fun set(setting: Setting, choice: Choice)
    suspend fun record(on: Boolean)

    /** Takes a photo, or in a continuous release mode a series of them for as long as [held] is true. */
    suspend fun takePhoto(held: StateFlow<Boolean>)

    /** [x] and [y] go from 0 to 1 over the frame. */
    suspend fun focusAt(x: Float, y: Float)

    /** Magnifies the live picture around the focus point, in steps up to [CameraState.zooms]. 0 shows all. */
    suspend fun zoom(step: Int)

    /** Whether the phone, and not the dials of the camera, decides the exposure. */
    suspend fun takeDials(on: Boolean)

    /** All files, the newest first. */
    suspend fun files(): List<CameraFile>
    suspend fun size(file: CameraFile): Long
    suspend fun preview(file: CameraFile, detail: Detail): Preview?

    /** Where the camera focused, over the upright photo. Null if the file does not say. */
    suspend fun focusOf(file: CameraFile): FocusBox?

    /** Whether the photographer gave the photo a rating on the camera. */
    suspend fun marked(file: CameraFile): Boolean

    /** Reads the file in parts. [each] also hears how much of the file is there, up to 1. */
    suspend fun read(file: CameraFile, each: suspend (part: ByteArray, done: Float) -> Unit)

    /** Deletes the files from all cards that have them, and tells [gone] about each one. */
    suspend fun delete(files: List<CameraFile>, gone: (CameraFile) -> Unit)

    /** Null for a camera that takes no recipes. */
    val recipes: RecipeSlots? get() = null

    suspend fun close()
}

/** The places of a camera for the looks of its user. [CameraState.recipes] has what is in them. */
interface RecipeSlots {
    /** What the camera calls a slot. They count from 0. */
    fun slotName(slot: Int): String

    /** Reads a recipe from the file of another program, or from [Recipe.data]. Throws a [CameraMessage] if the camera cannot use it. */
    suspend fun recipe(file: ByteArray): Recipe

    /** Writes the recipe into a slot. The old one there is gone. */
    suspend fun put(slot: Int, recipe: Recipe)

    /** Empties a slot. If its recipe is in use, the camera goes back to a look of its own. */
    suspend fun remove(slot: Int)

    /** Changes one value of the look in use, from [CameraState.tuning]. The stored values stay, and null brings them all back. */
    suspend fun tune(name: String, choice: Choice?)

    /** The camera now takes its pictures with the recipe in this slot. */
    suspend fun use(slot: Int)
}

/** The name as the maker writes it on the camera: an outline in the words of an SVG, in a box of [width] by [height]. */
class Plate(val width: Int, val height: Int, val outline: String)

interface Brand {
    val name: String
    fun makes(device: DeviceInfo): Boolean

    /** What to do the first time, for the user. */
    val firstTime: List<String>

    /** What the files of the brand have beyond the standards. */
    val maker: Maker

    /** Null for a brand without files for recipes. */
    val recipes: RecipeFiles? get() = null

    /** Starts to control the camera. Throws [MustPair] if the camera has to learn about this phone first. */
    suspend fun start(link: PtpLink, device: DeviceInfo): Camera
}

/** The files with the recipes of a brand. */
interface RecipeFiles {
    /** Reads one without a camera. */
    suspend fun recipe(file: ByteArray): Recipe

    /** The recipe as a file that others can use. */
    fun file(recipe: Recipe): ByteArray

    /** What the user can change in a recipe, as [CameraState.tuning] has it for the look in use. */
    fun tuning(recipe: Recipe): Map<String, SettingState>

    /** The recipe with other values for some of [tuning]. */
    fun tune(recipe: Recipe, changes: Map<String, Choice>): Recipe

    /** The recipe under another name, or null if a camera cannot show this name. */
    fun rename(recipe: Recipe, name: String): Recipe?

    /** The endings of the files that the brand reads. The app writes the first one. */
    val endings: List<String>

    /** A page in the internet with more of them. */
    val source: String
}

/** The [camera] with this name shows a code on its screen. [answer] tells it whether the user saw the same code here, and ends the link. */
class MustPair(val camera: String, val code: String?, val answer: suspend (same: Boolean) -> Unit) : Exception("The camera wants to pair")

/** Something that the user should read, in English. The app translates it, so the [values] for %1 and so on stand beside the [text]. */
open class CameraMessage(val text: String, vararg val values: String) : Exception(fill(text, *values))

/** Puts the values into the places %1, %2 and so on. */
fun fill(text: String, vararg values: String) = Regex("%([1-9])").replace(text) { values.getOrNull(it.groupValues[1].toInt() - 1) ?: it.value }

/** A dial of the camera decides this setting. [Camera.takeDials] changes that. */
class OnTheDial(val setting: Setting) : CameraMessage("%1 is on a dial of the camera", setting.title)

/** The order is the order on the control screen. */
enum class Setting(val title: String) {
    Mode("Mode"),
    Aperture("Aperture"),
    Shutter("Shutter"),
    Iso("ISO"),
    Compensation("Exposure comp."),
    WhiteBalance("White balance"),
    Kelvin("Color temperature"),
    FileType("File type"),
    FrameSize("Size"),
    Tone("Tone"),
    Look("Look"),
    ImageArea("Image area"),
    FocusMode("Focus mode"),
    FocusArea("AF area"),
    Subject("Subject"),
    Metering("Metering"),
    Stabilizer("Stabilizer"),
    Release("Release mode"),
    ShutterType("Shutter type"),
    Microphone("Microphone"),
    WindFilter("Wind filter"),
}

/** One value of a setting. [id] belongs to the driver of the camera. */
data class Choice(val id: Any, val label: String)

data class SettingState(val current: Choice, val choices: List<Choice>, val writable: Boolean)

data class CameraState(
    val settings: Map<Setting, SettingState> = emptyMap(),
    val video: Boolean = false,
    val recording: Boolean = false,
    val battery: Int? = null,
    val shotsLeft: Int? = null,
    val phoneHasDials: Boolean = false,

    /** Whether the dials of the camera keep the exposure to themselves until the phone takes them. */
    val dialsDecide: Boolean = false,

    /** How many stops the camera finds the picture too bright, or too dark below 0. Null while it does not say. */
    val meter: Float? = null,

    /** The ISO that the camera chose, while it does that by itself and tells it. */
    val isoNow: Int? = null,

    /** The long exposure that runs now. */
    val exposes: Countdown? = null,

    /** The curve of the live picture. */
    val curve: Curve = Curve.Rec709,

    /** How many steps of magnification the live picture has, and the step now. */
    val zooms: Int = 0,
    val zoom: Int = 0,
    /** The slots of the camera for the user's own recipes, null for an empty one, and the slot in use. */
    val recipes: List<Recipe?> = emptyList(),
    val recipeInUse: Int? = null,
    /** The values of the look in use, by name, and whether one of them differs from the stored one. */
    val tuning: Map<String, SettingState> = emptyMap(),
    val tuned: Boolean = false,
    /** What the look in use does to the live picture, if the camera tells it. */
    val look: Taste? = null,
    /** Counts the files that the camera wrote since the start. */
    val newFiles: Int = 0,
    /** What the camera did on its own, for the user to read. The number tells two equal notes apart. */
    val note: String? = null,
    val noteNumber: Int = 0,
    val lost: String? = null,
) {
    fun label(setting: Setting) = settings[setting]?.current?.label

    /** Whether the camera takes photos for as long as the button is down. The drivers of all brands start the names of these modes so. */
    val continuous get() = !video && label(Setting.Release)?.startsWith("Continuous") == true

    /** The time of the shutter, if it is a second or more. */
    val longExposure: Duration? get() = label(Setting.Shutter)?.takeIf { it.endsWith('"') }?.dropLast(1)?.toDoubleOrNull()?.takeIf { it >= 1 }?.seconds
}

/** Something that takes [time], and began at [start]. */
data class Countdown(val time: Duration, val start: TimeMark) {
    /** From 1 down to 0. */
    val left get() = (1 - start.elapsedNow() / time).toFloat().coerceIn(0f, 1f)
}

/** A recipe for the colors and the tones of the pictures. [about] says it in words, [taste] shows it, and [data] belongs to the driver of the camera. */
class Recipe(val name: String, val about: String, val data: ByteArray, val taste: Taste) {
    override fun equals(other: Any?) = other is Recipe && data.contentEquals(other.data)
    override fun hashCode() = data.contentHashCode()
}

/** How much of a photo to read: a thumbnail, enough for the screen, or each pixel. */
enum class Detail { Small, Screen, Full }

/** A JPEG out of a file. It stands upright after so many quarter turns clockwise. */
class Preview(val jpeg: ByteArray, val turns: Int)

/** Less detail in the live picture gives more pictures a second on a weak link. */
enum class LiveQuality(val title: String) { Fast("Fast"), Normal("Normal"), Fine("Fine") }

enum class Curve { Rec709, NLog, Hlg }

/** One live picture, and what the camera says about it. */
class Frame(
    val jpeg: ByteArray,
    val boxes: List<FocusBox> = emptyList(),
    val inFocus: Boolean = false,
    /** Degrees, clockwise. */
    val roll: Float? = null,
    /** Left and right, from 0 to 1: first the level now, then the peak. */
    val sound: List<Float>? = null,
    val recordLeft: Int? = null,
    /** How much larger the picture is than one that shows all. */
    val zoom: Float = 1f,
)

/** The middle and the size, from 0 to 1 over the frame. */
data class FocusBox(val x: Float, val y: Float, val width: Float, val height: Float)

data class CameraFile(
    val id: Long, val name: String,
    /** YYYYMMDDThhmmss */
    val date: String,
    /** The same file on the second card. */
    val copies: List<Long> = emptyList(),
) {
    val day get() = date.take(8)

    /** A RAW and a JPEG of one photo share it. */
    val shot get() = "$day ${name.substringBeforeLast('.')}"
    val extension get() = name.substringAfterLast('.').uppercase()
    val video get() = extension in setOf("MOV", "MP4", "NEV", "R3D", "CRM")
    val jpeg get() = extension == "JPG"

    /** The kind in the words for the user. */
    val kind get() = if (jpeg) "JPEG" else if (extension == "HIF") "HEIF" else if (video) extension else "RAW"
}
