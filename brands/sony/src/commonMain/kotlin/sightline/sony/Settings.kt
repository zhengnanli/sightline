package sightline.sony

import sightline.camera.Prop
import sightline.camera.Setting
import sightline.camera.prop
import sightline.camera.short
import sightline.camera.shutterSpeed
import sightline.camera.stops
import sightline.camera.table

internal val props: Map<Setting, Prop> = mapOf(
    Setting.Mode to table(
        SonyProp.Mode, SonyProp.Mode,
        1 to "M", 2 to "P", 3 to "A", 4 to "S", 0x10002 to "P", 0x20003 to "A", 0x30004 to "S", 0x48000 to "Auto", 0x48001 to "Superior auto",
        7 to "Portrait", 0x58011 to "Sports", 0x58012 to "Sunset", 0x58013 to "Night scene", 0x58014 to "Landscape", 0x58015 to "Macro",
        0x58016 to "Hand-held twilight", 0x58017 to "Night portrait", 0x58018 to "Anti motion blur",
        0x78050 to "Movie P", 0x78051 to "Movie A", 0x78052 to "Movie S", 0x78053 to "Movie M", 0x78054 to "Movie auto",
        0x98059 to "S&Q P", 0x9805A to "S&Q A", 0x9805B to "S&Q S", 0x9805C to "S&Q M", 0x9805D to "S&Q auto",
        0xC8093 to "Interval P", 0xC8094 to "Interval A", 0xC8095 to "Interval S", 0xC8096 to "Interval M", 0xC8097 to "Interval auto",
    ),
    Setting.Aperture to prop(SonyProp.Aperture) { if (it in 1..0xFFFD) "f/" + short(it / 100.0) else "f/--" },
    Setting.Shutter to prop(SonyProp.Shutter) { if (it == 0L) "Bulb" else if (it == 0xFFFFFFFF) "--" else shutterSpeed(it) },
    // The high bits mark the values at the ends of the scale, and a noise reduction out of several photos, which is left out
    Setting.Iso to prop(SonyProp.Iso) { value -> (value and 0xFFFFFF).let { if (it == 0xFFFFFFL) "Auto" else if (value shr 24 and 0xF == 0L) it.toString() else null } },
    Setting.Compensation to prop(0x5010) { stops(it / 1000.0) },
    Setting.WhiteBalance to table(
        0x5005, 0x5005,
        2 to "Auto", 4 to "Daylight", 0x8011 to "Shade", 0x8010 to "Cloudy", 6 to "Incandescent", 0x8001 to "Fluorescent, warm white",
        0x8002 to "Fluorescent, cool white", 0x8003 to "Fluorescent, day white", 0x8004 to "Fluorescent, daylight", 7 to "Flash", 0x8030 to "Underwater",
        0x8012 to "Color temperature", 0x8020 to "Custom 1", 0x8021 to "Custom 2", 0x8022 to "Custom 3", 0x8023 to "Custom",
    ),
    Setting.Kelvin to prop(0xD20F) { "$it K" },
    // The camera offers the last two in place of the two before them while its files are HEIF
    Setting.FileType to table(0xD253, null, 1 to "RAW", 2 to "RAW + JPEG", 3 to "JPEG", 4 to "RAW + HEIF", 5 to "HEIF"),
    Setting.FrameSize to table(0xD203, null, 1 to "L", 2 to "M", 3 to "S"),
    Setting.Look to table(
        0xD0FA, 0xD0FA,
        1 to "Standard", 2 to "Portrait", 3 to "Neutral", 4 to "Vivid", 5 to "Vivid 2", 6 to "Film", 11 to "Film 2", 12 to "Film 3", 7 to "Instant",
        8 to "Soft high-key", 9 to "Black and white", 10 to "Sepia",
        0x101 to "Custom 1", 0x102 to "Custom 2", 0x103 to "Custom 3", 0x104 to "Custom 4", 0x105 to "Custom 5", 0x106 to "Custom 6",
    ),
    Setting.ImageArea to table(0xD211, null, 1 to "3:2", 2 to "16:9", 3 to "4:3", 4 to "1:1"),
    Setting.FocusMode to table(0x500A, 0x500A, 2 to "AF-S", 0x8005 to "AF-A", 0x8004 to "AF-C", 0x8006 to "DMF", 1 to "MF"),
    Setting.FocusArea to table(
        SonyProp.FocusArea, SonyProp.FocusArea,
        1 to "Wide", 2 to "Zone", 3 to "Center fix", 0x101 to "Spot S", 0x102 to "Spot M", 0x103 to "Spot L", 0x104 to "Expand spot",
        0x201 to "Tracking, wide", 0x202 to "Tracking, zone", 0x203 to "Tracking, center fix", 0x204 to "Tracking, spot S", 0x205 to "Tracking, spot M",
        0x206 to "Tracking, spot L", 0x207 to "Tracking, expand spot",
    ),
    Setting.Metering to table(
        0x500B, 0x500B,
        0x8001 to "Multi", 0x8002 to "Center", 0x8003 to "Entire screen", 0x8004 to "Spot", 0x8005 to "Spot, large", 0x8006 to "Highlight",
    ),
    Setting.Stabilizer to table(0xD0D9, null, 1 to "Off", 2 to "On"),
    Setting.Release to table(
        0x5013, null,
        1 to "Single", 0x18010 to "Continuous Hi+", 0x10002 to "Continuous Hi", 0x18015 to "Continuous Mid", 0x18012 to "Continuous Lo",
        0x38004 to "Self-timer 10 s", 0x38003 to "Self-timer 5 s", 0x38005 to "Self-timer 2 s",
    ),
    Setting.ShutterType to table(0xD0DF, null, 1 to "Auto", 2 to "Mechanical", 3 to "Electronic"),
)

/** Whether a dial of the camera decides the setting until the app takes the dials. [mode] is the name of the mode now. */
internal fun isOnADial(setting: Setting, mode: String?) = when (setting) {
    Setting.Mode, Setting.Iso, Setting.Compensation -> true
    Setting.Aperture -> mode?.substringAfterLast(' ') in setOf("M", "A")
    Setting.Shutter -> mode?.substringAfterLast(' ') in setOf("M", "S")
    else -> false
}

/** The areas that have a place, which the phone can move. */
internal val movable = setOf(2, 0x101, 0x102, 0x103, 0x104, 0x202, 0x204, 0x205, 0x206, 0x207).map { it.toLong() }.toSet()

/** Bits 16 to 19 of the mode say what the camera does. */
internal fun isMovie(mode: Long) = (mode shr 16 and 0xF) in 7..12 && mode != 0x98060L
