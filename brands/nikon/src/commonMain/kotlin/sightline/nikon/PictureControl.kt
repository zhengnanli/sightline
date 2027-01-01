package sightline.nikon

import kotlin.math.roundToInt
import sightline.camera.CameraMessage
import sightline.camera.Choice
import sightline.camera.Recipe
import sightline.camera.SettingState
import sightline.camera.Taste

/**
 * A Picture Control as the camera sends it: 36 bytes, and 578 more if it has its own tone curve. The files .NCP and
 * .NP3 hold the same values in records. See docs/nikon.md.
 */
internal object PictureControl {
    const val SIZE = 36
    private const val CURVE = 578

    private const val AUTO = -128

    /** The places of contrast and brightness. */
    private val BENDS = 28..29

    /**
     * One value: its place in the data, its place in what [NikonOp.GetPicCtrlCapability] tells, and the kind of its
     * record in a .NP3 file. Most count in quarters.
     */
    class Knob(val name: String, val place: Int, val capability: Int, val record: Int, val values: IntProgression, val label: (Int) -> String = ::signed)

    val knobs = listOf(
        Knob("Effect", 22, 0, 0, 0..100 step 10) { "$it%" },
        Knob("Sharpening", 25, 2, 0x600, -12..36),
        Knob("Mid-range", 26, 3, 0x1600, -20..20),
        Knob("Clarity", 27, 4, 0x700, -20..20),
        Knob("Contrast", 28, 5, 0x800, -12..12),
        Knob("Brightness", 29, 6, 0x900, -6..6),
        Knob("Saturation", 30, 7, 0xA00, -12..12),
        Knob("Hue", 31, 8, 0xB00, -12..12),
        Knob("Filter", 32, 9, 0, 0..4) { listOf("Off", "Yellow", "Orange", "Red", "Green")[it] },
        Knob("Toning", 33, 10, 0, 0..9) {
            listOf("Off", "Sepia", "Cyanotype", "Red", "Yellow", "Green", "Blue green", "Blue", "Purple blue", "Red purple")[it]
        },
    )

    /** What the user can change. Contrast and brightness have no say over a tone curve. */
    fun tuning(data: ByteArray, capability: ByteArray): Map<String, SettingState> = knobs.filter {
        capability.getOrElse(it.capability) { 0 } < 0 && !(hasCurve(data) && it.place in BENDS)
    }.associate { knob ->
        fun choice(value: Int) = Choice(value.toByte(), if (value == AUTO) "Auto" else knob.label(value))
        val now = data[knob.place].toInt()
        val auto = capability[knob.capability].toInt() and 1 == 1
        val values = listOfNotNull(AUTO.takeIf { auto }) + knob.values
        knob.name to SettingState(choice(if (now in values) now else values.minBy { kotlin.math.abs(it - now) }), values.map(::choice), true)
    }

    /** The same for a recipe without a camera. First come the values that [taste] can show. For a tone curve, contrast and brightness say how to bend it. */
    fun tuning(data: ByteArray): Map<String, SettingState> {
        val mono = data[0].toInt() in MONO
        return knobs.filter { if (it.place in 30..31) !mono else if (it.place in 32..33) mono else it.place > 22 }.sortedBy { it.place < 28 }.associate { knob ->
            val now = if (hasCurve(data) && knob.place in BENDS) 0 else data[knob.place].toInt()
            val choices = (listOfNotNull(AUTO.takeIf { it == now }) + knob.values).map { Choice(it.toByte(), if (it == AUTO) "Auto" else knob.label(it)) }
            knob.name to SettingState(choices.find { it.id == now.toByte() } ?: choices.first { it.id == 0.toByte() }, choices, true)
        }
    }

    fun tune(data: ByteArray, changes: Map<String, Choice>): Recipe {
        val new = data.copyOf()
        for ((name, choice) in changes) new[knobs.first { it.name == name }.place] = choice.id as Byte
        if ("Toning" in changes) new[34] = if (new[33] <= 0) 0 else if (new[34] > 0) new[34] else 16 // without a density, a toning does nothing
        if (hasCurve(data)) {
            bend(new, if ("Contrast" in changes) new[28] / 12f else 0f, if ("Brightness" in changes) new[29] / 6f else 0f)
            for (place in BENDS) new[place] = data[place]
        }
        return recipe(new)!!
    }

    /** Does to a tone curve what contrast and brightness do without one: to its points, and to its table. */
    private fun bend(data: ByteArray, contrast: Float, brightness: Float) {
        fun bent(y: Float) = (y + contrast * between(y * 10) { CONTRAST[it] } + brightness * between(y * 10) { BRIGHTNESS[it] }).coerceIn(0f, 1f)
        if (contrast == 0f && brightness == 0f) return
        for (point in 0 until data[SIZE + 8]) (SIZE + 10 + 2 * point).let { at -> data[at] = (bent((data[at].toInt() and 0xFF) / 255f) * 255).roundToInt().toByte() }
        for (at in SIZE + 64 until SIZE + CURVE step 2) {
            val level = (bent(((data[at].toInt() and 0xFF shl 8) or (data[at + 1].toInt() and 0xFF)) / 32767f) * 32767).roundToInt()
            data[at] = (level shr 8).toByte()
            data[at + 1] = level.toByte()
        }
    }

    fun rename(data: ByteArray, name: String): Recipe? {
        if (name.isBlank() || name.length > 19 || name.any { it !in ' '..'~' }) return null
        return recipe(data.copyOf().also { new -> for (at in 0 until 20) new[2 + at] = name.trim().getOrNull(at)?.code?.toByte() ?: 0 })
    }

    private fun hasCurve(data: ByteArray) = data[35].toInt() == 1

    /** The number of a base in the files, and in the camera. */
    private val bases = mapOf(1 to 1, 0x3C2 to 2, 0xC3 to 3, 0x64D to 4, 0x486 to 5, 0x4C7 to 6, 0x548 to 7, 0x802 to 11)
    private const val FLEXIBLE = 0x20
    private const val MONOCHROME = 4

    /** Two of the creative ones are black and white, too. */
    private val MONO = setOf(MONOCHROME, 9, 10)

    /** What the camera starts from when a file says nothing about it: 36 bytes with the usual sharpening. */
    fun plain(base: Int) = ByteArray(SIZE).also { data ->
        data[0] = base.toByte()
        listOf(8, 4, 2).forEachIndexed { at, value -> data[25 + at] = value.toByte() }
    }

    /** Null for an empty slot. */
    fun recipe(data: ByteArray): Recipe? {
        if (data.size < SIZE || data[0].toInt() == 0) return null
        val values = knobs.drop(1).mapNotNull { knob ->
            when (val value = data[knob.place].toInt()) {
                0 -> null
                AUTO -> "${knob.name} Auto"
                !in knob.values -> "${knob.name} ?"
                else -> "${knob.name} ${knob.label(value)}"
            }
        }
        val base = lookName(data[0].toInt() and 0xFF) ?: "Unknown base"
        return Recipe(text(data, 2), (listOf(base) + values + listOfNotNull("Own curve".takeIf { hasCurve(data) })).joinToString("  ·  "), data, taste(data))
    }

    /** Measured on the live picture of a Z f, except for a curve and four of the nine tonings. */
    private fun taste(data: ByteArray): Taste {
        val base = data[0].toInt()
        fun steps(place: Int) = data[place].toInt().takeIf { it != AUTO }?.div(4f) ?: 0f
        val contrast = steps(28) / 3
        val brightness = steps(29) / 1.5f
        fun table(step: Int) = (SIZE + 64 + 2 * step).let { at -> (data[at].toInt() and 0xFF shl 8) or (data[at + 1].toInt() and 0xFF) } / 32767f
        val curve = FloatArray(256) { level ->
            val x = level / 255f
            fun of(change: FloatArray?) = if (change == null) 0f else between(x * 10) { change[it] }
            val y = (x + of(TONES[base]) + contrast * of(CONTRAST) + brightness * of(BRIGHTNESS)).coerceIn(0f, 1f)
            if (hasCurve(data) && data.size >= SIZE + CURVE) between(y * 255, ::table) else y
        }
        return Taste(
            curve, (if (base == 3 || base == 5) 1.06f else 1f) * (1 - 0.09f * contrast) * (1 - 0.08f * brightness) * (1 + steps(30) * 0.14f), steps(31) * 1.8f,
            FILTERS.getOrElse(data[32].toInt()) { FILTERS[0] }.takeIf { base in MONO },
            TONINGS.getOrNull(data[33].toInt() - 1)?.let { (blue, red) -> blue * data[34] / 16 to red * data[34] / 16 },
        )
    }

    private inline fun between(place: Float, value: (Int) -> Float): Float {
        val low = place.toInt()
        val part = place - low
        return if (part == 0f) value(low) else value(low) * (1 - part) + value(low + 1) * part
    }

    /** How much lighter than Standard the others are, at 0, 10, 20 ... 100% of the signal. */
    private val TONES = mapOf(
        2 to floatArrayOf(0.003f, 0.028f, 0.035f, 0.037f, 0.026f, -0.002f, -0.029f, -0.046f, -0.059f, -0.058f, -0.058f),
        3 to floatArrayOf(-0.006f, -0.036f, -0.049f, -0.035f, -0.011f, -0.005f, -0.004f, -0.014f, -0.025f, -0.027f, -0.030f),
        5 to floatArrayOf(0.000f, 0.019f, 0.036f, 0.043f, 0.033f, 0.007f, -0.021f, -0.025f, -0.027f, -0.028f, -0.029f),
        6 to floatArrayOf(-0.003f, -0.031f, -0.040f, -0.040f, -0.032f, -0.023f, -0.019f, -0.024f, -0.026f, -0.023f, -0.020f),
        7 to floatArrayOf(0.030f, 0.076f, 0.071f, 0.050f, 0.018f, -0.017f, -0.049f, -0.060f, -0.071f, -0.078f, -0.086f),
    )

    /** The same for a contrast of +3 and for a brightness of +1.5. */
    private val CONTRAST = floatArrayOf(-0.003f, -0.050f, -0.065f, -0.058f, -0.037f, -0.006f, 0.030f, 0.060f, 0.070f, 0.059f, 0.048f)
    private val BRIGHTNESS = floatArrayOf(0.007f, 0.041f, 0.058f, 0.069f, 0.077f, 0.080f, 0.079f, 0.071f, 0.055f, 0.033f, 0.010f)

    /** How a filter weighs red, green and blue: none, yellow, orange, red, green. */
    private val FILTERS = listOf(
        listOf(0.205f, 0.675f, 0.120f), listOf(0.370f, 0.640f, -0.010f), listOf(0.567f, 0.405f, 0.028f), listOf(0.833f, 0.151f, 0.016f), listOf(0.123f, 0.894f, -0.017f),
    )

    /** The blue and the red at a density of 4, from sepia to red purple. Yellow, blue green, purple blue and red purple are guesses. */
    private val TONINGS = listOf(
        -0.08f to 0.07f, 0.08f to -0.02f, -0.05f to 0.10f, -0.09f to 0.02f, -0.05f to -0.045f, 0.02f to -0.10f, 0.09f to -0.11f, 0.11f to -0.03f, 0.04f to 0.09f,
    )

    private fun signed(quarters: Int): String {
        val size = if (quarters < 0) -quarters else quarters
        return (if (quarters < 0) "−" else if (quarters > 0) "+" else "") + size / 4 + listOf("", ".25", ".5", ".75")[size % 4]
    }

    private fun text(bytes: ByteArray, at: Int) = bytes.drop(at).take(20).takeWhile { it.toInt() != 0 }.map { it.toInt().toChar() }.joinToString("").trim()

    /** A recipe out of a file, or out of what the camera sent. */
    suspend fun read(bytes: ByteArray, factory: suspend (base: Int) -> ByteArray): Recipe {
        val ours = bytes.size == SIZE || bytes.size == SIZE + CURVE
        return recipe(if (ours) bytes else fromFile(bytes, factory)) ?: throw CameraMessage("The file is empty")
    }

    /** Turns a file into the data for the camera. [factory] gives the Picture Control of the camera with this number: what the file does not say stays like there. */
    suspend fun fromFile(file: ByteArray, factory: suspend (base: Int) -> ByteArray): ByteArray {
        val records = records(file)
        val old = records[1]
        val name = old?.let { text(it, 4) } ?: records[0x200]?.let { text(it, 0) } ?: throw CameraMessage(NOT_ONE)
        val base = (old?.drop(24) ?: records[0x300]?.asList()).orEmpty().take(2).fold(0) { sum, byte -> sum shl 8 or (byte.toInt() and 0xFF) }
        if (base == FLEXIBLE) throw CameraMessage("%1 is a Flexible Color recipe. The camera takes this kind only from its card: Manage Picture Control, then Load/save", name)
        val data = factory(bases[base] ?: throw CameraMessage("Sightline does not know the base of %1", name)).copyOf(SIZE)
        for (at in 0 until 20) data[2 + at] = name.getOrNull(at)?.takeIf { at < 19 && it in ' '..'~' }?.code?.toByte() ?: 0
        data[23] = 0

        /** The files count from 0x80. The old ones have whole steps, and the camera has quarters. */
        fun value(raw: Byte, step: Int): Byte = when (raw.toInt() and 0xFF) {
            0 -> AUTO.toByte()
            1, 0xFF -> 0 // the curve decides, or it does not apply
            else -> (((raw.toInt() and 0xFF) - 0x80) * step).coerceIn(-127, 127).toByte()
        }

        /** The effects for black and white count from 0 or from 0x80. */
        fun effect(raw: Byte): Byte = if (raw.toInt() == -1) 0 else (raw.toInt() and 0x7F).toByte()
        if (old != null) {
            data[27] = 0 // it is older than clarity
            for ((at, place) in listOf(28 to 25, 29 to 28, 30 to 29, 31 to 30, 32 to 31)) data[place] = value(old[at], 4)
            for (at in 0..2) data[32 + at] = effect(old[33 + at])
        } else {
            for (knob in knobs) records[knob.record]?.let { data[knob.place] = value(it[0], 1) }
            for ((at, kind) in listOf(0xC00, 0xD00, 0xE00).withIndex()) records[kind]?.let { data[32 + at] = effect(it[0]) }
        }
        val curve = records[2]?.takeIf { it.size == CURVE }
        data[35] = if (curve == null) 0 else 1
        if (curve != null) for (place in BENDS) data[place] = 0
        return data + (curve ?: ByteArray(0))
    }

    /** The recipe as a .NP3 file of version 0300, for other cameras and programs. The camera loads it from the folder NIKON/CUSTOMPC of a card. */
    fun toFile(data: ByteArray): ByteArray {
        val number = data[0].toInt()
        val base = bases.entries.find { it.value == number }?.key ?: throw CameraMessage("Nobody knows how a file names %1, so this recipe stays here", lookName(number).orEmpty())
        val mono = number == MONOCHROME
        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
        fun wide(value: Int) = bytes(value shr 24, value shr 16, value shr 8, value)
        fun record(kind: Int, content: ByteArray) = wide(kind) + wide(content.size) + content
        fun quarters(place: Int) = data[place].toInt().let { bytes(if (it == AUTO) 0 else 0x80 + it, 4) }
        fun tone(place: Int) = if (hasCurve(data)) bytes(1, 4) else quarters(place)
        val no = bytes(0xFF, 4)
        var file = byteArrayOf(0x4E, 0x43, 0x50, 0) + record(0x100, "0300".encodeToByteArray()) + record(0x200, data.copyOfRange(2, 22)) +
            record(0x300, bytes(base shr 8, base)) + record(0x400, bytes(0, 0)) + record(0x500, bytes(0xFF, 1)) + record(0x600, quarters(25)) +
            record(0x700, quarters(27)) + record(0x800, tone(28)) + record(0x900, tone(29)) +
            record(0xA00, if (mono) no else quarters(30)) + record(0xB00, if (mono) no else quarters(31)) +
            record(0xC00, if (mono) bytes(0x80 + data[32], 0) else bytes(0xFF, 0)) + record(0xD00, if (mono) bytes(0x80 + data[33], 0) else bytes(0xFF, 0)) +
            record(0xE00, if (mono && data[33] > 0) quarters(34) else no)
        for (kind in 0xF00..0x1400 step 0x100) file += record(kind, bytes(0xFF, 1))
        file += record(0x1500, bytes(0xFF, 0x0A)) + record(0x1600, quarters(26))
        if (hasCurve(data)) file += record(2, data.copyOfRange(SIZE, SIZE + CURVE))
        return file + wide(0)
    }

    private const val NOT_ONE = "This is not a Picture Control. Choose a file with the ending .NP3 or .NCP"

    /** "NCP" and a zero, then records: a kind, a length, and that many bytes. A kind of 0 ends them. */
    private fun records(file: ByteArray): Map<Int, ByteArray> {
        if (file.size < 16 || !file.copyOf(4).contentEquals(byteArrayOf(0x4E, 0x43, 0x50, 0))) throw CameraMessage(NOT_ONE)
        val records = mutableMapOf<Int, ByteArray>()
        fun number(at: Int) = (0..3).fold(0) { sum, next -> sum shl 8 or (file[at + next].toInt() and 0xFF) }
        var at = 4
        while (at + 8 <= file.size && number(at) != 0) {
            val size = number(at + 4)
            if (size < 1 || size > file.size - at - 8) throw CameraMessage("The file is damaged")
            records[number(at)] = file.copyOfRange(at + 8, at + 8 + size)
            at += 8 + size
        }
        if (records[1]?.let { it.size < 36 } == true || records[0x300]?.let { it.size < 2 } == true) throw CameraMessage("The file is damaged")
        return records
    }
}
