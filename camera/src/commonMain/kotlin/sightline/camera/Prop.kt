package sightline.camera

import kotlin.math.abs
import kotlin.math.roundToInt
import sightline.ptp.Value

/** Where a camera keeps a setting, for photos and for video, and how its values read. A value without a name does not come to the screens. */
class Prop(val photo: Int?, val video: Int?, val label: (Value) -> String?) {
    fun code(isVideo: Boolean) = if (isVideo) video else photo
}

fun prop(photo: Int?, video: Int? = photo, label: (Long) -> String?) = Prop(photo, video) { value -> if (value is Value.Number) label(value.number) else null }

fun table(photo: Int?, video: Int?, vararg names: Pair<Int, String>): Prop {
    val byNumber = names.associate { it.first.toLong() to it.second }
    return prop(photo, video) { byNumber[it] }
}

fun onOff(photo: Int?, video: Int?) = table(photo, video, 0 to "Off", 1 to "On")

/** What the screens show of a setting. [raw] writes a value that has no name, for a report. */
fun <T : Any> settingState(now: T, offered: List<T>, writable: Boolean, raw: (T) -> String, label: (T) -> String?) =
    SettingState(Choice(now, label(now) ?: raw(now)), offered.mapNotNull { value -> label(value)?.let { Choice(value, it) } }, writable)

fun Value.raw() = if (this is Value.Number) "0x" + number.toString(16).uppercase() else "?"

/** At most one digit after the point, and none if it is zero. */
fun short(value: Double): String {
    val tenths = (value * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
}

/** A time out of two numbers of 16 bits, the numerator first. */
fun shutterSpeed(raw: Long): String? {
    val top = (raw shr 16 and 0xFFFF).toDouble()
    val bottom = (raw and 0xFFFF).toDouble()
    return when {
        top == 0.0 || bottom == 0.0 -> null
        top < bottom && (top == 1.0 || bottom != 10.0) -> "1/" + short(bottom / top) // but tenths of a second stay so
        else -> short(top / bottom) + "\""
    }
}

/** The cameras cut thirds: 0.333 and 0.666. */
fun stops(value: Double): String {
    val sign = if (value < -0.05) "−" else if (value > 0.05) "+" else ""
    val tenths = (abs(value) * 10 + 0.04).roundToInt()
    return "$sign${tenths / 10}.${tenths % 10}"
}
