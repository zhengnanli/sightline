package sightline.nikon

import kotlin.math.abs
import kotlin.math.roundToInt
import sightline.camera.Setting
import sightline.ptp.Value

/** Where a camera keeps a setting, for photos and for video, and how its values read. */
internal class Prop(val photo: Int?, val video: Int?, val label: (Value) -> String?) {
    fun code(isVideo: Boolean) = if (isVideo) video else photo
}

private fun prop(photo: Int?, video: Int?, label: (Long) -> String?) =
    Prop(photo, video) { value -> if (value is Value.Number) label(value.number) else null }

private fun table(photo: Int?, video: Int?, vararg names: Pair<Int, String>): Prop {
    val byNumber = names.associate { it.first.toLong() to it.second }
    return prop(photo, video) { byNumber[it] }
}

private fun onOff(photo: Int?, video: Int?) = table(photo, video, 0 to "Off", 1 to "On")

internal val props: Map<Setting, Prop> = mapOf(
    Setting.Mode to table(NikonProp.ExposureMode, NikonProp.ExposureMode, 1 to "M", 2 to "P", 3 to "A", 4 to "S", 0x8010 to "Auto"),
    Setting.Aperture to prop(0x5007, 0xD1A9) { if (it in 1..0xFFFE) "f/" + short(it / 100.0) else null },
    Setting.Shutter to prop(0xD100, 0xD1A8, ::shutter),
    Setting.Iso to prop(0xD0B4, 0xD1AA) { it.toString() },
    Setting.AutoIso to onOff(0xD054, 0xD0AD),
    Setting.Compensation to prop(0x5010, 0xD1AB) { stops(it / 1000.0) },
    Setting.WhiteBalance to table(
        0x5005, 0xD23A,
        2 to "Auto", 0x8016 to "Natural light auto", 4 to "Sunny", 0x8010 to "Cloudy", 0x8011 to "Shade",
        6 to "Incandescent", 5 to "Fluorescent", 7 to "Flash", 0x8012 to "Color temperature", 0x8013 to "Preset",
        0x8015 to "Same as photo",
    ),
    Setting.Kelvin to prop(0xD01E, 0xD21A) { "$it K" },
    Setting.FileType to prop(0x5004, NikonProp.MovieFileType, ::fileType),
    Setting.FrameSize to Prop(0x5003, 0xD0A0, ::frameSize),
    Setting.PictureControl to prop(0xD200, 0xD237, { lookName(it.toInt()) }),
    Setting.ImageArea to table(0xD030, 0xD20F, 0 to "FX", 2 to "DX", 4 to "1:1", 5 to "16:9"),
    Setting.FocusMode to table(0xD061, 0xD1FA, 0 to "AF-S", 1 to "AF-C", 2 to "AF-F", 3 to "MF", 4 to "MF", 5 to "AF-A"),
    Setting.FocusArea to table(
        0xD05D, 0xD1F8,
        0x8017 to "Pinpoint", 0x8010 to "Single point", 2 to "Dynamic S", 0x8013 to "Dynamic M", 0x8014 to "Dynamic L",
        0x8018 to "Wide S", 0x8019 to "Wide L", 0x801E to "Wide C1", 0x801F to "Wide C2",
        0x8012 to "3D tracking", 0x8033 to "Subject tracking", 0x8011 to "Auto area",
    ),
    Setting.Subject to table(
        0x1D005, 0x1D006,
        0 to "Off", 1 to "Auto", 2 to "People", 3 to "Animals", 4 to "Vehicles", 5 to "Birds", 6 to "Airplanes",
    ),
    Setting.Metering to table(0x500B, 0xD1AF, 3 to "Matrix", 2 to "Center", 4 to "Spot", 0x8010 to "Highlight"),
    Setting.Stabilizer to table(0xD138, 0xD1F9, 0 to "Off", 1 to "On", 2 to "Sport", 100 to "Same as photo"),
    Setting.Release to table(
        0x5013, null,
        1 to "Single", 0x8010 to "Continuous L", 2 to "Continuous H", 0x8019 to "Continuous H+",
        0x810F to "Continuous 15 fps", 0x811E to "Continuous 30 fps", 0x8011 to "Self-timer",
    ),
    Setting.ShutterType to table(
        NikonProp.ShutterType, null,
        2 to "Auto", 0 to "Mechanical", 1 to "Electronic front curtain", -1 to "Electronic (silent)",
    ),
    Setting.Microphone to table(null, 0xD0A2, 0 to "Auto", 1 to "Manual", 2 to "Off"),
    Setting.WindFilter to onOff(null, 0xD0AA),
)

private val tones = arrayOf(0 to "SDR", 1 to "N-Log", 2 to "HLG")

/** The tone has a property of its own for each kind of video file. */
internal fun toneProp(fileType: Long?): Prop = table(
    0x1D01C,
    when (fileType?.let { it shr 16 and 0xFF }) {
        1L -> 0x1D001 // H.265
        2L -> 0x1D028 // N-RAW
        else -> null
    },
    *tones,
)

/** These follow from the others, so the app reads them again when the camera changes the first one. */
internal val dependents = mapOf(
    Setting.Mode to Setting.entries.toSet(),
    Setting.FileType to setOf(Setting.FrameSize, Setting.Tone, Setting.ImageArea),
    Setting.Tone to setOf(Setting.Iso, Setting.PictureControl),
    Setting.WhiteBalance to setOf(Setting.Kelvin),
    Setting.AutoIso to setOf(Setting.Iso),
    Setting.FocusMode to setOf(Setting.FocusArea),
)

/** At most one digit after the point, and none if it is zero. */
private fun short(value: Double): String {
    val tenths = (value * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
}

/** Two numbers of 16 bits: seconds as a fraction. */
private fun shutter(raw: Long): String? {
    val top = (raw shr 16 and 0xFFFF).toDouble()
    val bottom = (raw and 0xFFFF).toDouble()
    return when {
        raw == 0xFFFFFFFF -> "Bulb"
        raw == 0xFFFFFFFE -> "X-sync"
        raw == 0xFFFFFFFD -> "Time"
        top == 0.0 || bottom == 0.0 -> null
        top < bottom -> "1/" + short(bottom / top)
        else -> short(top / bottom) + "\""
    }
}

/** The cameras cut thirds: 0.333 and 0.666. */
private fun stops(value: Double): String {
    val sign = if (value < -0.05) "−" else if (value > 0.05) "+" else ""
    val tenths = (abs(value) * 10 + 0.04).roundToInt()
    return "$sign${tenths / 10}.${tenths % 10}"
}

/** Photos have a small number. Video has bytes for the codec, the bits of a color and the container. */
private fun fileType(raw: Long): String? {
    if (raw < 14) return photoTypes[raw.toInt()]
    val codec = when (raw shr 16 and 0xFF) {
        0L -> "H.264"
        1L -> "H.265"
        2L -> "N-RAW"
        0x10L -> "ProRes 422 HQ"
        0x11L -> "ProRes RAW HQ"
        0x31L -> "R3D NE"
        else -> return null
    }
    val container = when (raw and 0xFF) {
        0L -> " MOV"
        1L -> " MP4"
        else -> ""
    }
    return "$codec ${raw shr 8 and 0xFF}-bit$container"
}

private val photoTypes = listOf("Basic", "Basic★", "Normal", "Normal★", "Fine", "Fine★").let { grades ->
    grades.map { "JPEG $it" } + "TIFF" + "RAW" + grades.map { "RAW + JPEG $it" }
}

/** Photos have a text. Video has the width, the height, the pictures a second, and a factor of slow motion. */
private fun frameSize(value: Value): String? = when (value) {
    is Value.Text -> value.text
    is Value.Number -> {
        val raw = value.number
        val slow = if (raw shr 8 and 0x3F == 1L && raw and 0xFF >= 10) " ×${(raw and 0xFF) / 10}" else ""
        "${raw shr 48 and 0xFFFF}×${raw shr 32 and 0xFFFF} ${raw shr 16 and 0xFF}p$slow"
    }
}

private val standardLooks = listOf(
    "Standard", "Neutral", "Vivid", "Monochrome", "Portrait", "Landscape", "Flat", "Auto",
    "Flat Monochrome", "Deep Tone Monochrome", "Rich Tone Portrait",
)
private val creativeLooks = listOf(
    "Dream", "Morning", "Pop", "Sunday", "Somber", "Dramatic", "Silence", "Bleached", "Melancholic", "Pure",
    "Denim", "Toy", "Sepia", "Blue", "Red", "Pink", "Charcoal", "Graphite", "Binary", "Carbon",
)

/** The name of a Picture Control. The custom ones have names of their own, too. */
internal fun lookName(number: Int): String? = when (number) {
    in 1..11 -> standardLooks[number - 1]
    100 -> "Same as photo"
    in 101..120 -> creativeLooks[number - 101]
    in 201..209 -> "Custom ${number - 200}"
    in 301..309 -> "Cloud ${number - 300}"
    else -> null
}
