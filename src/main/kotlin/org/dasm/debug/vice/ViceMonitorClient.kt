package org.dasm.debug.vice

import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/** Something VICE reports on its own (request ID 0xffffffff), e.g. when a checkpoint is hit. */
sealed class ViceEvent {
    /** The CPU stopped (checkpoint, step, or any command sent while running) at [pc]. */
    data class Stopped(val pc: Int) : ViceEvent()

    data class Resumed(val pc: Int) : ViceEvent()

    /** The CPU hit a JAM instruction at [pc]. */
    data class Jam(val pc: Int) : ViceEvent()

    /** A checkpoint was hit; comes before [Registers] and [Stopped]. */
    data class CheckpointHit(val checkpoint: ViceCheckpoint) : ViceEvent()

    /** Register values sent with a stop, by register ID (names: [ViceMonitorClient.registerNames]). */
    data class Registers(val values: Map<Int, Int>) : ViceEvent()
}

data class ViceCheckpoint(
    val id: Int,
    val hit: Boolean,
    val start: Int,
    val end: Int,
    val stopWhenHit: Boolean,
    val enabled: Boolean,
    val operation: Int,
    val temporary: Boolean,
    val hitCount: Int,
)

class ViceMonitorException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Client for VICE's binary monitor (`-binarymonitor`, VICE 3.5+; protocol in the VICE manual, "The binary remote
 * monitor"). Behaviour checked against VICE 3.9 xplus4 (probe of 2026-12-02):
 * - any command sent while the emulator runs stops it, and it stays stopped until [resume];
 * - setting a temporary checkpoint resumes the emulator by itself ("run to");
 * - [stepInstructions] with `stepOver = true` runs JSRs and interrupts through.
 *
 * Requests are synchronous (one caller at a time is enough for a debugger); [onEvent] is called on the reader
 * thread, [onDisconnect] once when the connection ends.
 */
class ViceMonitorClient(
    private val socket: Socket,
    private val onEvent: (ViceEvent) -> Unit,
    private val onDisconnect: () -> Unit = {},
) : Closeable {
    private val output: OutputStream = socket.getOutputStream()
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, Pending>()

    @Volatile
    private var closed = false

    /** Register ID → name (PC, A, X, Y, SP, FL, LIN, CYC, …), read on first use. */
    val registerNames: Map<Int, String> by lazy { registersAvailable() }

    private class Pending(val finalType: Int) {
        val future = CompletableFuture<List<Response>>()
        val responses = mutableListOf<Response>()
    }

    class Response(val type: Int, val error: Int, val body: ByteBuffer)

    init {
        Thread(::readLoop, "VICE binary monitor reader").apply { isDaemon = true }.start()
    }

    // ---------------------------------------------------------------- commands

    fun ping() {
        request(PING)
    }

    /** VICE version, e.g. "3.9.0.0". */
    fun version(): String {
        val b = request(VICE_INFO).body
        val length = b.u8()
        return (0 until length).joinToString(".") { b.u8().toString() }
    }

    /** Memory bank name → ID (`cpu`, `ram`, `rom`, `io`, …). */
    fun banks(): Map<String, Int> {
        val b = request(BANKS_AVAILABLE).body
        return buildMap {
            repeat(b.u16()) {
                val next = b.position() + 1 + b.u8()
                val id = b.u16()
                val name = b.string(b.u8())
                put(name, id)
                b.position(next)
            }
        }
    }

    /** Current register values by name. */
    fun registers(): Map<String, Int> {
        val values = parseRegisters(request(REGISTERS_GET, byteArrayOf(MAIN_MEMSPACE)).body)
        return named(values)
    }

    /** [values] (by register ID, e.g. from [ViceEvent.Registers]) by register name. */
    fun named(values: Map<Int, Int>): Map<String, Int> = values.entries.associate { (id, v) -> (registerNames[id] ?: "#$id") to v }

    /** Reads [start]..[end] (inclusive) from [bank] without side effects (no I/O register reads). */
    fun readMemory(start: Int, end: Int, bank: Int = 0): ByteArray {
        val body = buffer(8).put(0).putShort(start.toShort()).putShort(end.toShort()).put(MAIN_MEMSPACE).putShort(bank.toShort())
        val b = request(MEMORY_GET, body.array()).body
        val length = b.u16().let { if (it == 0 && end - start + 1 == 0x10000) 0x10000 else it }
        return ByteArray(length).also { b.get(it) }
    }

    /** An exec checkpoint on [start]..[end]. A [temporary] one resumes the emulator at once (VICE behaviour). */
    fun setCheckpoint(start: Int, end: Int = start, temporary: Boolean = false, operation: Int = OP_EXEC): ViceCheckpoint {
        val body = buffer(9).putShort(start.toShort()).putShort(end.toShort())
            .put(1).put(1).put(operation.toByte()).put(if (temporary) 1 else 0).put(MAIN_MEMSPACE)
        return parseCheckpoint(request(CHECKPOINT_SET, body.array(), finalType = CHECKPOINT_INFO).body)
    }

    fun deleteCheckpoint(id: Int) {
        request(CHECKPOINT_DELETE, buffer(4).putInt(id).array())
    }

    fun checkpoints(): List<ViceCheckpoint> =
        requestAll(CHECKPOINT_LIST, ByteArray(0)).filter { it.type == CHECKPOINT_INFO }.map { parseCheckpoint(it.body) }

    /** Runs [count] instructions; [stepOver] runs subroutines and interrupts through. Stops with [ViceEvent.Stopped]. */
    fun stepInstructions(count: Int = 1, stepOver: Boolean) {
        request(ADVANCE_INSTRUCTIONS, buffer(3).put(if (stepOver) 1 else 0).putShort(count.toShort()).array())
    }

    /** Runs until the current subroutine returns (RTS/RTI). Stops with [ViceEvent.Stopped]. */
    fun stepOut() {
        request(EXECUTE_UNTIL_RETURN)
    }

    /** Leaves the monitor; the emulator runs. */
    fun resume() {
        request(EXIT)
    }

    /** Loads [file] (path as VICE sees it) and, with [run], starts it. Checkpoints set before survive it. */
    fun autostart(file: String, run: Boolean = true) {
        val name = file.toByteArray(Charsets.UTF_8)
        require(name.size <= 255) { "Path too long for VICE autostart: $file" }
        val body = buffer(4 + name.size).put(if (run) 1 else 0).putShort(0).put(name.size.toByte()).put(name)
        request(AUTOSTART, body.array(), timeoutMs = 30_000)
    }

    /** Ends the emulator. */
    fun quit() {
        request(QUIT, timeoutMs = 3_000)
    }

    override fun close() {
        closed = true
        try {
            socket.close()
        } catch (_: IOException) {
        }
    }

    // ---------------------------------------------------------------- protocol

    private fun registersAvailable(): Map<Int, String> {
        val b = request(REGISTERS_AVAILABLE, byteArrayOf(MAIN_MEMSPACE)).body
        return buildMap {
            repeat(b.u16()) {
                val next = b.position() + 1 + b.u8()
                val id = b.u8()
                b.u8() // size in bits
                put(id, b.string(b.u8()))
                b.position(next)
            }
        }
    }

    private fun request(command: Int, body: ByteArray = ByteArray(0), finalType: Int = command, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Response =
        requestAll(command, body, finalType, timeoutMs).last()

    private fun requestAll(command: Int, body: ByteArray, finalType: Int = command, timeoutMs: Long = DEFAULT_TIMEOUT_MS): List<Response> {
        if (closed) throw ViceMonitorException("Not connected to VICE")
        val id = nextId.getAndIncrement()
        val p = Pending(finalType)
        pending[id] = p
        try {
            val header = buffer(11 + body.size).put(STX).put(API_VERSION).putInt(body.size).putInt(id).put(command.toByte()).put(body)
            synchronized(output) {
                output.write(header.array())
                output.flush()
            }
            val responses = p.future.get(timeoutMs, TimeUnit.MILLISECONDS)
            val last = responses.last()
            if (last.error != 0) throw ViceMonitorException("VICE error 0x%02x for command 0x%02x".format(last.error, command))
            return responses
        } catch (e: TimeoutException) {
            throw ViceMonitorException("VICE did not answer command 0x%02x".format(command), e)
        } catch (e: ExecutionException) {
            throw ViceMonitorException("Connection to VICE lost", e.cause)
        } catch (e: IOException) {
            if (e is ViceMonitorException) throw e
            throw ViceMonitorException("Connection to VICE lost", e)
        } finally {
            pending.remove(id)
        }
    }

    private fun readLoop() {
        try {
            val header = ByteArray(12)
            while (true) {
                input.readFully(header)
                val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                if (h.get(0) != STX) throw ViceMonitorException("Bad response start byte 0x%02x".format(h.get(0)))
                val length = h.getInt(2)
                val type = h.get(6).toInt() and 0xff
                val error = h.get(7).toInt() and 0xff
                val id = h.getInt(8)
                val body = ByteArray(length).also { input.readFully(it) }
                val response = Response(type, error, ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN))
                if (id == EVENT_ID) {
                    event(response)?.let(onEvent)
                } else {
                    val p = pending[id] ?: continue
                    p.responses += response
                    if (type == p.finalType || error != 0) p.future.complete(p.responses.toList())
                }
            }
        } catch (e: Exception) {
            val cause = if (e is EOFException) ViceMonitorException("VICE closed the connection") else e
            pending.values.forEach { it.future.completeExceptionally(cause) }
            closed = true
            onDisconnect()
        }
    }

    private fun event(r: Response): ViceEvent? = when (r.type) {
        STOPPED -> ViceEvent.Stopped(r.body.u16())
        RESUMED -> ViceEvent.Resumed(r.body.u16())
        JAM -> ViceEvent.Jam(r.body.u16())
        CHECKPOINT_INFO -> ViceEvent.CheckpointHit(parseCheckpoint(r.body))
        REGISTERS_GET -> ViceEvent.Registers(parseRegisters(r.body))
        else -> null
    }

    companion object {
        const val OP_LOAD = 1
        const val OP_STORE = 2
        const val OP_EXEC = 4

        const val DEFAULT_PORT = 6502
        private const val DEFAULT_TIMEOUT_MS = 5_000L

        private const val STX: Byte = 0x02
        private const val API_VERSION: Byte = 0x02
        private const val EVENT_ID = -1 // 0xffffffff
        private const val MAIN_MEMSPACE: Byte = 0

        // Command and response types.
        const val MEMORY_GET = 0x01
        const val CHECKPOINT_INFO = 0x11
        const val CHECKPOINT_SET = 0x12
        const val CHECKPOINT_DELETE = 0x13
        const val CHECKPOINT_LIST = 0x14
        const val REGISTERS_GET = 0x31
        const val JAM = 0x61
        const val STOPPED = 0x62
        const val RESUMED = 0x63
        const val ADVANCE_INSTRUCTIONS = 0x71
        const val EXECUTE_UNTIL_RETURN = 0x73
        const val PING = 0x81
        const val BANKS_AVAILABLE = 0x82
        const val REGISTERS_AVAILABLE = 0x83
        const val VICE_INFO = 0x85
        const val EXIT = 0xaa
        const val QUIT = 0xbb
        const val AUTOSTART = 0xdd

        /**
         * Connects to VICE on [port], retrying until [timeoutMs] has passed (VICE opens the port a moment after it
         * starts). [isAlive] stops the retries early, e.g. when the emulator process has exited.
         */
        fun connect(
            port: Int = DEFAULT_PORT,
            timeoutMs: Long = 15_000,
            isAlive: () -> Boolean = { true },
            onEvent: (ViceEvent) -> Unit,
            onDisconnect: () -> Unit = {},
        ): ViceMonitorClient {
            val deadline = System.currentTimeMillis() + timeoutMs
            var last: IOException? = null
            while (System.currentTimeMillis() < deadline && isAlive()) {
                val socket = Socket()
                try {
                    socket.connect(InetSocketAddress("127.0.0.1", port), 1_000)
                    socket.tcpNoDelay = true
                    return ViceMonitorClient(socket, onEvent, onDisconnect)
                } catch (e: IOException) {
                    socket.close()
                    last = e
                    Thread.sleep(200)
                }
            }
            throw ViceMonitorException("Could not connect to VICE's binary monitor on port $port", last)
        }

        private fun buffer(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

        private fun ByteBuffer.u8(): Int = get().toInt() and 0xff
        private fun ByteBuffer.u16(): Int = short.toInt() and 0xffff
        private fun ByteBuffer.string(length: Int): String = ByteArray(length).also { get(it) }.toString(Charsets.US_ASCII)

        private fun parseRegisters(b: ByteBuffer): Map<Int, Int> = buildMap {
            repeat(b.u16()) {
                val next = b.position() + 1 + b.u8()
                val id = b.u8()
                put(id, b.u16())
                b.position(next)
            }
        }

        private fun parseCheckpoint(b: ByteBuffer): ViceCheckpoint {
            val id = b.int
            val hit = b.u8() != 0
            val start = b.u16()
            val end = b.u16()
            val stop = b.u8() != 0
            val enabled = b.u8() != 0
            val op = b.u8()
            val temporary = b.u8() != 0
            val hitCount = b.int
            return ViceCheckpoint(id, hit, start, end, stop, enabled, op, temporary, hitCount)
        }
    }
}
