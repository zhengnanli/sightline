package sightline.canon

import kotlin.math.abs
import sightline.camera.Setting

/** Where a Canon keeps a setting, how many bytes of the number count, and how its values read. Photos and videos share them. */
internal class Prop(val code: Int, private val bytes: Int, private val label: (Words) -> String?) {
    fun label(value: Words) = label.invoke(value)

    /** The other bytes can have anything in them. */
    fun clean(value: Words): Words = if (bytes == 4) value else value.map { it and (1L shl 8 * bytes) - 1 }
}

private fun prop(code: Int, bytes: Int, label: (Int) -> String?) = Prop(code, bytes) { label(it.first().toInt()) }

private fun table(code: Int, bytes: Int, vararg names: Pair<Int, String>): Prop {
    val byNumber = names.toMap()
    return prop(code, bytes) { byNumber[it] }
}

internal const val AV = "Av"
internal const val MOVIE = 0x14L
internal const val KELVIN = 9L

internal val props: Map<Setting, Prop> = mapOf(
    Setting.Mode to table(
        CanonProp.Mode, 2,
        0 to "P", 1 to "Tv", 2 to AV, 3 to "M", 4 to "Bulb", 5 to "A-DEP", 6 to "DEP", 7 to "C1", 0x10 to "C2", 0x11 to "C3", 0x37 to "Fv",
        9 to "Auto", 0x13 to "Creative auto", 0x16 to "Auto", 0x33 to "Hybrid auto", 0x14 to "Movie", 0x19 to "Scene",
        0x0A to "Night portrait", 0x0B to "Sports", 0x0C to "Portrait", 0x0D to "Landscape", 0x0E to "Close-up", 0x0F to "No flash",
        0x17 to "Night scene", 0x18 to "Backlight HDR", 0x1B to "Food", 0x2D to "Panning", 0x32 to "Self-portrait", 0x34 to "Smooth skin",
    ),
    Setting.Aperture to prop(CanonProp.Aperture, 2) { code -> ladder(apertures, code, first = 0x08)?.let { "f/$it" } ?: "Auto".takeIf { code == 0 || code == 0xFFFF || code == 0xB0 } },
    Setting.Shutter to prop(CanonProp.Shutter, 2) { code -> ladder(speeds, code, first = 0x10) ?: when (code) { 0 -> "Auto"; 0x04, 0x0C -> "Bulb"; else -> null } },
    Setting.Iso to prop(0xD103, 2) { code -> ladder(isos, code, first = 0x40) ?: "Auto".takeIf { code <= 1 } },
    Setting.Compensation to prop(0xD104, 1) { stops(it.toByte().toInt()) },
    Setting.WhiteBalance to table(
        CanonProp.WhiteBalance, 1,
        0 to "Auto", 23 to "Auto, white", 1 to "Daylight", 8 to "Shade", 2 to "Cloudy", 3 to "Tungsten", 4 to "Fluorescent", 5 to "Flash",
        KELVIN.toInt() to "Color temperature", 6 to "Custom", 15 to "Custom 2", 16 to "Custom 3", 18 to "Custom 4", 19 to "Custom 5",
        10 to "PC-1", 11 to "PC-2", 12 to "PC-3", 20 to "PC-4", 21 to "PC-5",
    ),
    Setting.Kelvin to prop(CanonProp.Kelvin, 4) { "$it K" },
    Setting.FileType to Prop(CanonProp.ImageFormat, 4) { words -> words.drop(1).chunked(4).map { fileType(it) ?: return@Prop null }.joinToString(" + ") },
    Setting.PictureStyle to table(
        0xD110, 1,
        0x87 to "Auto", 0x81 to "Standard", 0x82 to "Portrait", 0x83 to "Landscape", 0x88 to "Fine detail", 0x84 to "Neutral", 0x85 to "Faithful",
        0x86 to "Monochrome", 0x21 to "User 1", 0x22 to "User 2", 0x23 to "User 3",
    ),
    Setting.FocusMode to table(CanonProp.FocusMode, 4, 0 to "One-Shot", 1 to "Servo", 2 to "AI Focus", 3 to "MF"),
    Setting.FocusArea to table(
        0xD1BA, 4,
        0 to "Quick", 10 to "Spot", 1 to "1 point", 5 to "Expand, cross", 6 to "Expand, around", 4 to "Zone", 7 to "Large zone, wide", 8 to "Large zone, tall",
        11 to "Flexible zone 1", 12 to "Flexible zone 2", 13 to "Flexible zone 3", 14 to "Whole area", 2 to "Face + tracking", 3 to "Many points", 9 to "Tracking",
    ),
    Setting.Subject to table(0xD229, 4, 0 to "Off", 4 to "Auto", 1 to "People", 2 to "Animals", 3 to "Vehicles"),
    Setting.Metering to table(
        0xD107, 1,
        3 to "Evaluative", 4 to "Partial", 1 to "Spot", 5 to "Center", 0 to "Center", 2 to "Average", 6 to "Spot at the AF point", 7 to "Multi-spot",
    ),
    Setting.Release to table(
        0xD106, 2,
        0 to "Single", 0x13 to "Single, quiet", 6 to "Single, silent", 1 to "Continuous", 5 to "Continuous L", 4 to "Continuous H", 0x12 to "Continuous H+",
        0x14 to "Continuous, quiet", 0x16 to "Continuous L, quiet", 0x15 to "Continuous H, quiet", 0x10 to "Self-timer 10 s", 0x11 to "Self-timer 2 s",
        7 to "Self-timer, series",
    ),
    Setting.ShutterType to table(0xD21A, 4, 0 to "Electronic front curtain", 3 to "Electronic"),
)

/**
 * The codes of aperture, shutter and ISO go up by 8 for each stop. Between two stops, 3 and 5 are the thirds and 4 is the half.
 * The names are the usual round ones, so they need a table: four for each stop, and a dash where there is none.
 */
private fun ladder(names: List<String>, code: Int, first: Int): String? {
    val place = listOf(0, 3, 4, 5).indexOf(code % 8)
    return if (code < first || place < 0) null else names.getOrNull((code - first) / 8 * 4 + place)?.takeIf { it != "-" }
}

private val apertures = ("1 1.1 1.2 1.2  1.4 1.6 1.8 1.8  2 2.2 2.5 2.5  2.8 3.2 3.5 3.5  4 4.5 4.5 5  5.6 6.3 6.7 7.1  8 9 9.5 10  11 13 13 14  " +
    "16 18 19 20  22 25 27 29  32 36 38 40  45 51 54 57  64 72 76 81  91").names()

private val speeds = ("30\" 25\" 20\" 20\"  15\" 13\" 10\" 10\"  8\" 6\" 6\" 5\"  4\" 3.2\" 3\" 2.5\"  2\" 1.6\" 1.5\" 1.3\"  1\" 0.8\" 0.7\" 0.6\"  " +
    "0.5\" 0.4\" 0.3\" 0.3\"  1/4 1/5 1/6 1/6  1/8 1/10 1/10 1/13  1/15 1/20 1/20 1/25  1/30 1/40 1/45 1/50  1/60 1/80 1/90 1/100  " +
    "1/125 1/160 1/180 1/200  1/250 1/320 1/350 1/400  1/500 1/640 1/750 1/800  1/1000 1/1250 1/1500 1/1600  1/2000 1/2500 1/3000 1/3200  " +
    "1/4000 1/5000 1/6000 1/6400  1/8000 1/10000 1/12000 1/12800  1/16000 1/20000 1/24000 1/25600  1/32000 1/40000 1/48000 1/51200  1/64000").names()

private val isos = ("50 64 - 80  100 125 - 160  200 250 - 320  400 500 - 640  800 1000 - 1250  1600 2000 - 2500  3200 4000 - 5000  6400 8000 - 10000  " +
    "12800 16000 - 20000  25600 32000 - 40000  51200 64000 - 80000  102400 128000 - 160000  204800 256000 - 320000  409600 - - -  819200").names()

private fun String.names() = split(' ').filter { it.isNotEmpty() }

/** Eighths of a stop, where 3 and 5 stand for the thirds. */
private fun stops(eighths: Int): String? {
    val part = mapOf(0 to 0, 3 to 3, 4 to 5, 5 to 7)[abs(eighths) % 8] ?: return null
    return (if (eighths < 0) "−" else if (eighths > 0) "+" else "") + "${abs(eighths) / 8}.$part"
}

private fun fileType(four: Words): String? {
    val (_, kind, size, compression) = four.map { it.toInt() }
    return when (kind) {
        6 -> if (compression == 3) "cRAW" else listOf("RAW", "mRAW", "sRAW").getOrNull(size)
        1 -> mapOf(0 to "L", 1 to "M", 2 to "S", 5 to "M1", 6 to "M2", 0xE to "S1", 0xF to "S2", 0x10 to "S3")[size]?.let { "JPEG $it" + if (compression == 2) " normal" else "" }
        else -> null
    }
}
