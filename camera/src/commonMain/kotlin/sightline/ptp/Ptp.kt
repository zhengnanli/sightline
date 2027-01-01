package sightline.ptp

import kotlin.time.Instant

/** Operations, answers and events of the standard (ISO 15740). The codes of a brand are in its own package. */
object Op {
    const val GetDeviceInfo = 0x1001
    const val OpenSession = 0x1002
    const val CloseSession = 0x1003
    const val GetStorageIds = 0x1004
    const val GetObjectHandles = 0x1007
    const val GetObjectInfo = 0x1008
    const val GetObject = 0x1009
    const val GetThumb = 0x100A
    const val DeleteObject = 0x100B
    const val GetPropDesc = 0x1014
    const val GetPropValue = 0x1015
    const val SetPropValue = 0x1016
}

object Answer {
    const val Ok = 0x2001
    const val OperationNotSupported = 0x2005
    const val PropNotSupported = 0x200A
    const val WriteProtected = 0x200D
    const val AccessDenied = 0x200F
    const val Busy = 0x2019
    const val SessionAlreadyOpen = 0x201E
}

object Event {
    const val ObjectAdded = 0x4002
    const val PropChanged = 0x4006
}

class PtpEvent(val code: Int, val params: List<Long>)

class Reply(val code: Int, val params: List<Long>, val data: ByteArray) {
    val ok get() = code == Answer.Ok
}

/** The way to a camera. It runs one operation at a time, because PTP has no other way. */
interface PtpLink {
    suspend fun run(op: Int, vararg params: Long, data: ByteArray? = null): Reply

    /** What the camera sent on its own since the last call. Some brands keep this for an operation of their own. */
    fun events(): List<PtpEvent>
    suspend fun close()
}

/** The link is gone. No operation will work on it again. */
class LinkLost(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The camera refused an operation. */
class Refused(val op: Int, val code: Int) : Exception("The camera refused 0x${op.toString(16)} with 0x${code.toString(16)}")

suspend fun PtpLink.must(op: Int, vararg params: Long, data: ByteArray? = null): Reply =
    run(op, *params, data = data).also { if (!it.ok) throw Refused(op, it.code) }

class DeviceInfo(
    val operations: Set<Int>, val maker: String, val model: String, val firmware: String,
) {
    /** The maker and the model in the words for the user. A Canon has its maker in the model already. */
    val name: String get() {
        val own = model.replace('_', ' ').trim()
        val who = maker.substringBefore(' ').substringBefore('.')
        return if (own.startsWith(who, ignoreCase = true)) own else "$who $own"
    }

    companion object {
        fun parse(data: ByteArray): DeviceInfo = with(Reader(data)) {
            skip(8) // the version of the standard, and the number and the version of the vendor
            string()
            skip(2)
            val operations = codes()
            repeat(4) { codes() } // events, properties, formats of pictures and of files
            DeviceInfo(operations, string(), string(), string())
        }
    }
}

/** A value of a property: a number, or a text for the type 0xFFFF. */
sealed interface Value {
    data class Number(val number: Long) : Value
    data class Text(val text: String) : Value
}

/** The type of a property. Arrays and numbers of 128 bits are missing: no setting of the app has them. */
class ValueType(private val code: Int) {
    private val size = when (code) {
        1, 2 -> 1
        3, 4 -> 2
        5, 6 -> 4
        7, 8 -> 8
        TEXT -> 0
        else -> throw IllegalArgumentException("Type $code of a property")
    }

    fun read(from: Reader): Value {
        if (code == TEXT) return Value.Text(from.string())
        val raw = when (size) {
            1 -> from.u8().toLong()
            2 -> from.u16().toLong()
            4 -> from.u32()
            else -> from.u64()
        }
        val unused = 64 - 8 * size
        return Value.Number(if (code % 2 == 1) raw shl unused shr unused else raw) // odd types have a sign
    }

    fun write(value: Value): ByteArray = when (value) {
        is Value.Text -> Writer().string(value.text).done()
        is Value.Number -> Writer().number(value.number, size).done()
    }

    private companion object { const val TEXT = 0xFFFF }
}

/** What a camera says about a property: its value now, and the values that it takes. */
class PropDesc(val type: ValueType, val writable: Boolean, val current: Value, val choices: List<Value>) {
    companion object {
        /** [codeSize] is 2 in the standard, and 4 for the longer codes of some brands. */
        fun parse(data: ByteArray, codeSize: Int = 2): PropDesc = with(Reader(data, codeSize)) {
            val type = ValueType(u16())
            val writable = u8() == 1
            type.read(this) // the value of the factory
            val current = type.read(this)
            val choices = when (if (left > 0) u8() else 0) {
                1 -> range(type.read(this), type.read(this), type.read(this))
                2 -> List(u16()) { type.read(this) }
                else -> emptyList()
            }
            PropDesc(type, writable, current, choices)
        }

        /** The numbers of a range. Empty if it has more than anybody could choose from. */
        fun range(first: Value, last: Value, step: Value): List<Value> {
            if (first !is Value.Number || last !is Value.Number || step !is Value.Number) return emptyList()
            if (step.number <= 0 || (last.number - first.number) / step.number > 1000) return emptyList()
            return (first.number..last.number step step.number).map { Value.Number(it) }
        }
    }
}

/** A file or a folder on a card. [date] is like 20260131T120000. */
class ObjectInfo(val handle: Long, val format: Int, val size: Long, val name: String, val date: String) {
    companion object {
        const val FOLDER = 0x3001

        fun parse(handle: Long, data: ByteArray): ObjectInfo {
            val names = Reader(data, 52)
            return ObjectInfo(handle, Reader(data, 4).u16(), Reader(data, 8).u32(), names.string(), names.string().take(15))
        }
    }
}

/** A time in seconds since 1970, in the form that PTP has for it. */
fun ptpTime(seconds: Long) = Instant.fromEpochSeconds(seconds).toString().filter { it.isDigit() || it == 'T' }

/** A list of numbers, as PTP sends it. Empty if the camera refused. */
fun Reply.numbers(): List<Long> = if (ok && data.size >= 4) with(Reader(data)) { List(u32().toInt()) { u32() } } else emptyList()
