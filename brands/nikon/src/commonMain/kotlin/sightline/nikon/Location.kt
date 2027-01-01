package sightline.nikon

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// How a phone tells a Nikon camera over Bluetooth where it is. docs/nikon.md has the whole way

/** The four messages of 17 bytes with which a camera and a phone show each other that they speak the same protocol. */
class SmartHandshake(
    /** The number of the phone. The camera calls for it when it looks for the phone again, so it stays the same. */
    identity: ByteArray,
    private val time: ByteArray,
    /** Blowfish as a chain (CBC, no padding) with [KEY] and [START]. */
    private val cipher: (ByteArray) -> ByteArray,
) {
    val first = byteArrayOf(1) + time + identity

    /** The third message, or null if the second one is not from a camera. */
    fun answer(second: ByteArray): ByteArray? {
        if (second.size < 17 || second[0].toInt() != 2) return null
        val theirs = second.copyOfRange(1, 9)
        val proof = second.copyOfRange(9, 17)
        val salt = SALTS.find { seal(it + theirs + time).contentEquals(proof) } ?: return null
        return byteArrayOf(3) + time + seal(salt + time + theirs)
    }

    private fun seal(message: ByteArray) = cipher(message).let { it.copyOfRange(it.size - 8, it.size) }

    companion object {
        val KEY = "ffffaa5511223300".hexToByteArray()
        val START = "0102030405060708".hexToByteArray()
        val SALTS = listOf(
            "704066e40433d552", "ed4b8fac15f7e47b", "24471f118b5ea1fc", "05960c312b8c7f41",
            "fda588c1eba8b1f3", "991660561bd3d550", "cd32687fa9e28a30", "2a8fe834dec7ebf4",
        ).map { it.hexToByteArray() }
    }
}

/** Where the phone was, and when: year, month, day, hour, minute, second in UTC. */
class Fix(val latitude: Double, val longitude: Double, val altitude: Double, val satellites: Int, val utc: List<Int>)

/** The 41 bytes for the camera. */
fun locationMessage(fix: Fix): ByteArray {
    val height = abs(fix.altitude).roundToInt().coerceAtMost(0xFFFF)
    val message = listOf(0x7F, 0) + angle(fix.latitude, 'N', 'S') + angle(fix.longitude, 'E', 'W') +
        listOf(fix.satellites.coerceIn(0, 99), (if (fix.altitude < 0) 'M' else 'P').code, height and 0xFF, height shr 8) +
        listOf(fix.utc[0] and 0xFF, fix.utc[0] shr 8) + fix.utc.drop(1) + listOf(0, 1) + "WGS-84".map { it.code } + List(10) { 0 }
    return ByteArray(message.size) { message[it].toByte() }
}

/** The side, degrees, minutes, and the hundredths and ten-thousandths of a minute. */
private fun angle(degrees: Double, plus: Char, minus: Char): List<Int> {
    val all = (abs(degrees) * 600_000).roundToLong()
    return listOf((if (degrees < 0) minus else plus).code) + listOf(all / 600_000, all / 10_000 % 60, all / 100 % 100, all % 100).map { it.toInt() }
}
