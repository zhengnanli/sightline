package sightline.ptp

import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readByteArray
import io.ktor.utils.io.writeFully
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel as Queue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException

/** PTP over TCP (CIPA DC-005): a connection for operations, and one for events. */
class PtpIp private constructor(
    private val command: Channel, private val event: Channel,
) : PtpLink {
    private val oneAtATime = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var transaction = 0L
    private var open = true

    private val news = Queue<PtpEvent>(64, BufferOverflow.DROP_OLDEST)

    /** The last refusal, so that the log has the same one only once in a row. */
    private var refused: Pair<Int, Int>? = null

    init {
        // The camera waits until somebody reads its events, and closes the link if nobody answers its probes.
        scope.launch {
            try {
                while (true) {
                    val packet = event.receive()
                    if (packet.type == PROBE_REQUEST) event.send(PROBE_RESPONSE)
                    if (packet.type == EVENT) news.trySend(Reader(packet.payload).run { PtpEvent(u16(), skip(4).let { List(left / 4) { u32() } }) })
                }
            } catch (_: Exception) {
                // The next operation finds out that the link is gone.
            }
        }
    }

    override fun events() = generateSequence { news.tryReceive().getOrNull() }.toList()

    /** An operation runs to its end even if its caller goes away: half an answer would shift all later ones. */
    override suspend fun run(op: Int, vararg params: Long, data: ByteArray?): Reply = oneAtATime.withLock {
        if (!open) throw LinkLost("The link to the camera is closed")
        withContext(NonCancellable + Dispatchers.IO) { // Android allows no network on the thread of the screen
            try {
                withTimeout(ANSWER_TIME) { exchange(op, params, data) }
            } catch (e: Exception) {
                drop()
                throw LinkLost(if (e is TimeoutCancellationException) "The camera does not answer" else "The camera closed the link", e)
            }
        }
    }

    private suspend fun exchange(op: Int, params: LongArray, data: ByteArray?): Reply {
        val id = transaction++
        val request = Writer().u32(if (data == null) 1 else 2).u16(op).u32(id)
        params.forEach { request.u32(it) }
        command.send(OPERATION, request.done())
        if (data != null) {
            command.send(START_DATA, Writer().u32(id).number(data.size.toLong(), 8).done())
            command.send(END_DATA, Writer().u32(id).bytes(data).done())
        }
        val parts = mutableListOf<ByteArray>()
        while (true) {
            val packet = command.receive()
            when (packet.type) {
                DATA, END_DATA -> parts += packet.payload
                RESPONSE -> {
                    val reader = Reader(packet.payload)
                    val code = reader.u16()
                    reader.skip(4)
                    if (code != Answer.Ok && code != Answer.Busy && refused != op to code) {
                        refused = op to code
                        println("Sightline: ${hex(op)} ${params.joinToString { hex(it.toInt()) }} was answered ${hex(code)}")
                    }
                    return Reply(code, List(reader.left / 4) { reader.u32() }, join(parts))
                }
            }
        }
    }

    private fun hex(number: Int) = "0x" + number.toUInt().toString(16).uppercase()

    /** Each part starts with the number of the transaction. */
    private fun join(parts: List<ByteArray>): ByteArray {
        val whole = ByteArray(parts.sumOf { it.size - 4 })
        var at = 0
        for (part in parts) {
            part.copyInto(whole, at, 4)
            at += part.size - 4
        }
        return whole
    }

    override suspend fun close() {
        if (open) withTimeoutOrNull(2.seconds) { runCatching { run(Op.CloseSession) } }
        drop()
    }

    private fun drop() {
        open = false
        scope.cancel()
        command.close()
        event.close()
    }

    private class Packet(val type: Int, val payload: ByteArray)

    private class Channel(private val socket: Socket) {
        private val input: ByteReadChannel = socket.openReadChannel()
        private val output: ByteWriteChannel = socket.openWriteChannel()

        suspend fun send(type: Int, payload: ByteArray = ByteArray(0)) {
            output.writeFully(Writer().u32(8L + payload.size).u32(type.toLong()).done() + payload)
            output.flush()
        }

        suspend fun receive(): Packet {
            val head = Reader(input.readByteArray(8))
            val size = head.u32() - 8
            if (size !in 0..MAX_PACKET) throw LinkLost("A packet of $size bytes")
            return Packet(head.u32().toInt(), input.readByteArray(size.toInt()))
        }

        fun close() = socket.close()
    }

    /** Why a camera refused a new link. */
    class NotAccepted(val busy: Boolean) : Exception(
        if (busy) "Another device uses the camera" else "The camera does not know this phone",
    )

    companion object {
        const val PORT = 15740
        private const val INIT_COMMAND = 1
        private const val INIT_COMMAND_ACK = 2
        private const val INIT_EVENT = 3
        private const val INIT_EVENT_ACK = 4
        private const val INIT_FAIL = 5
        private const val OPERATION = 6
        private const val RESPONSE = 7
        private const val EVENT = 8
        private const val START_DATA = 9
        private const val DATA = 10
        private const val END_DATA = 12
        private const val PROBE_REQUEST = 13
        private const val PROBE_RESPONSE = 14
        private const val MAX_PACKET = 256L shl 20
        private val ANSWER_TIME = 10.seconds
        private val USER_TIME = 60.seconds

        private val selector by lazy { SelectorManager(Dispatchers.IO) }

        /** [guid] and [name] tell the camera who we are. It keeps them when it pairs. With [asks], it may wait for the user before it answers. */
        suspend fun connect(host: String, port: Int, guid: ByteArray, name: String, asks: Boolean = false): PtpIp =
            withContext(Dispatchers.IO) { greet(host, port, guid, name, if (asks) USER_TIME else ANSWER_TIME) }

        private suspend fun greet(host: String, port: Int, guid: ByteArray, name: String, patience: Duration): PtpIp {
            val channels = mutableListOf<Channel>()
            try {
                val command = withTimeout(ANSWER_TIME) { dial(host, port) }.also { channels += it }
                delay(300.milliseconds) // some Nikon cameras close a link that starts to talk at once
                val hello = Writer().bytes(guid)
                name.forEach { hello.u16(it.code) }
                command.send(INIT_COMMAND, hello.u16(0).u32(0x10000).done())
                val number = withTimeout(patience) { expect(command, INIT_COMMAND_ACK) }.u32()
                return withTimeout(ANSWER_TIME) {
                    val event = dial(host, port).also { channels += it }
                    event.send(INIT_EVENT, Writer().u32(number).done())
                    expect(event, INIT_EVENT_ACK)
                    PtpIp(command, event)
                }
            } catch (e: Throwable) {
                channels.forEach { it.close() }
                throw e
            }
        }

        private suspend fun dial(host: String, port: Int) =
            Channel(aSocket(selector).tcp().connect(InetSocketAddress(host, port)) { noDelay = true })

        private suspend fun expect(channel: Channel, type: Int): Reader {
            val packet = channel.receive()
            if (packet.type == INIT_FAIL) throw NotAccepted(busy = Reader(packet.payload).u32() == 2L)
            if (packet.type != type) throw LinkLost("Packet ${packet.type} in place of $type")
            return Reader(packet.payload)
        }

        /** Whether something listens there. It sends nothing, so it does not disturb a camera. */
        suspend fun listens(host: String, port: Int = PORT): Boolean = withContext(Dispatchers.IO) {
            withTimeoutOrNull(1500.milliseconds) {
                try {
                    aSocket(selector).tcp().connect(InetSocketAddress(host, port)).close()
                    true
                } catch (_: IOException) {
                    false
                }
            } ?: false
        }
    }
}
