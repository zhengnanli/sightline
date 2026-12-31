package sightline

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import sightline.nikon.Fix
import sightline.nikon.SmartHandshake
import sightline.nikon.locationMessage

class LocationTest {
    private fun cipher(message: ByteArray) = Cipher.getInstance("Blowfish/CBC/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(SmartHandshake.KEY, "Blowfish"), IvParameterSpec(SmartHandshake.START))
        doFinal(message)
    }

    @Test
    fun handshake() {
        val ours = Random.nextBytes(8)
        val theirs = Random.nextBytes(8)
        val phone = SmartHandshake("0102030405060708".hexToByteArray(), ours, ::cipher)
        assertEquals(17, phone.first.size)
        for (salt in SmartHandshake.SALTS) { // the camera takes any of them
            val proof = cipher(salt + theirs + ours).takeLast(8).toByteArray()
            val expected = byteArrayOf(3) + ours + cipher(salt + ours + theirs).takeLast(8).toByteArray()
            assertContentEquals(expected, phone.answer(byteArrayOf(2) + theirs + proof))
        }
        assertNull(phone.answer(byteArrayOf(2) + theirs + ByteArray(8)))
    }

    /** The values of the example in the tests of Zync, and a place in the south below the sea. */
    @Test
    fun places() {
        val north = locationMessage(Fix(37.4219983, -122.084, 5.0, 6, listOf(2026, 10, 18, 12, 0, 0)))
        assertEquals("7f00" + "4e25191f63" + "577a050400" + "06" + "50" + "0500" + "ea070a120c0000" + "00" + "01" + "5747532d3834" + "0".repeat(20), north.toHexString())
        val south = locationMessage(Fix(-0.99999999, 179.99999999, -300.4, 120, listOf(2027, 1, 2, 3, 4, 5)))
        assertEquals("7f00" + "5301000000" + "45b4000000" + "63" + "4d" + "2c01" + "eb07010203" + "0405", south.toHexString().take(46))
    }
}
