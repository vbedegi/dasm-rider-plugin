package org.dasm.debug.vice

import junit.framework.TestCase
import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** [ViceMonitorClient] against a fake VICE that answers with the binary monitor's byte layouts. */
class ViceMonitorClientTest : TestCase() {
    private lateinit var fake: FakeVice
    private lateinit var client: ViceMonitorClient
    private val events = LinkedBlockingQueue<ViceEvent>()
    private val disconnected = CountDownLatch(1)

    override fun setUp() {
        super.setUp()
        fake = FakeVice()
        client = ViceMonitorClient.connect(fake.port, 5_000, onEvent = { events.put(it) }, onDisconnect = { disconnected.countDown() })
        fake.accepted()
    }

    override fun tearDown() {
        client.close()
        fake.close()
        super.tearDown()
    }

    fun testRequestHeaderAndPing() {
        fake.answer { _, _ -> listOf(Reply(0x81)) }
        client.ping()
        val r = fake.requests.single()
        assertEquals(0x81, r.command)
        assertEquals(1, r.id)
        assertEquals("02 02 00 00 00 00 01 00 00 00 81", hex(r.raw))
    }

    fun testCheckpointSetEncodingAndDecoding() {
        fake.answer { _, _ -> listOf(Reply(0x11, checkpointInfo(id = 3, start = 0x286c, end = 0x286c, temporary = true))) }
        val cp = client.setCheckpoint(0x286c, temporary = true)
        assertEquals("6c 28 6c 28 01 01 04 01 00", hex(fake.requests.single().body))
        assertEquals(ViceCheckpoint(3, false, 0x286c, 0x286c, true, true, ViceMonitorClient.OP_EXEC, true, 0), cp)
    }

    fun testCheckpointListCollectsAllInfos() {
        fake.answer { _, _ ->
            listOf(Reply(0x11, checkpointInfo(1, 0x1000, 0x1000)), Reply(0x11, checkpointInfo(2, 0x2000, 0x2001)), Reply(0x14, le(4, 2)))
        }
        assertEquals(listOf(1, 2), client.checkpoints().map { it.id })
    }

    fun testDeleteAndStepEncodings() {
        fake.answer { cmd, _ -> listOf(Reply(cmd)) }
        client.deleteCheckpoint(7)
        client.stepInstructions(1, stepOver = true)
        client.stepInstructions(3, stepOver = false)
        client.stepOut()
        client.resume()
        val r = fake.requests
        assertEquals(listOf(0x13, 0x71, 0x71, 0x73, 0xaa), r.map { it.command })
        assertEquals("07 00 00 00", hex(r[0].body))
        assertEquals("01 01 00", hex(r[1].body))
        assertEquals("00 03 00", hex(r[2].body))
    }

    fun testVersionBanksAndRegisters() {
        fake.answer { cmd, _ ->
            when (cmd) {
                0x85 -> listOf(Reply(0x85, bytes(4, 3, 9, 0, 0, 4, 0, 0, 0, 0)))
                0x82 -> listOf(Reply(0x82, le(2, 2) + bank(0, "cpu") + bank(1, "ram")))
                0x83 -> listOf(Reply(0x83, le(2, 3) + regInfo(3, 16, "PC") + regInfo(0, 8, "A") + regInfo(53, 16, "LIN")))
                0x31 -> listOf(Reply(0x31, le(2, 3) + reg(3, 0x286c) + reg(0, 0x10) + reg(53, 0x107)))
                else -> error("unexpected $cmd")
            }
        }
        assertEquals("3.9.0.0", client.version())
        assertEquals(mapOf("cpu" to 0, "ram" to 1), client.banks())
        assertEquals(mapOf("PC" to 0x286c, "A" to 0x10, "LIN" to 0x107), client.registers())
        assertEquals("00", hex(fake.requests.last().body))  // main CPU memspace
    }

    fun testReadMemory() {
        fake.answer { _, _ -> listOf(Reply(0x01, le(2, 3) + bytes(0xb8, 0x09, 0x00))) }
        assertEquals("b8 09 00", hex(client.readMemory(0xea, 0xec, bank = 1)))
        assertEquals("00 ea 00 ec 00 00 01 00", hex(fake.requests.single().body))
    }

    fun testAutostartEncoding() {
        fake.answer { _, _ -> listOf(Reply(0xdd)) }
        client.autostart("C:\\a.prg")
        assertEquals("01 00 00 08 " + hex("C:\\a.prg".toByteArray()), hex(fake.requests.single().body))
    }

    /** A checkpoint hit as VICE sends it: checkpoint info, registers, stopped, all with request ID 0xffffffff. */
    fun testEvents() {
        fake.event(Reply(0x11, checkpointInfo(1, 0x286c, 0x286c, hit = true)))
        fake.event(Reply(0x31, le(2, 1) + reg(3, 0x286c)))
        fake.event(Reply(0x62, le(2, 0x286c)))
        fake.event(Reply(0x63, le(2, 0x286c)))
        val hit = next() as ViceEvent.CheckpointHit
        assertTrue(hit.checkpoint.hit)
        assertEquals(ViceEvent.Registers(mapOf(3 to 0x286c)), next())
        assertEquals(ViceEvent.Stopped(0x286c), next())
        assertEquals(ViceEvent.Resumed(0x286c), next())
    }

    fun testErrorCodeBecomesException() {
        fake.answer { cmd, _ -> listOf(Reply(cmd, error = 0x81)) }
        try {
            client.deleteCheckpoint(99)
            fail("no exception")
        } catch (e: ViceMonitorException) {
            assertTrue(e.message, e.message!!.contains("0x81"))
        }
    }

    fun testDisconnectFailsPendingRequest() {
        fake.answer { _, _ -> fake.close(); emptyList() }
        try {
            client.ping()
            fail("no exception")
        } catch (e: ViceMonitorException) {
            // expected
        }
        assertTrue(disconnected.await(5, TimeUnit.SECONDS))
    }

    private fun next(): ViceEvent = events.poll(5, TimeUnit.SECONDS) ?: error("no event")

    // ---------------------------------------------------------------- fake VICE

    class Request(val id: Int, val command: Int, val body: ByteArray, val raw: ByteArray)
    class Reply(val type: Int, val body: ByteArray = ByteArray(0), val error: Int = 0)

    class FakeVice : AutoCloseable {
        private val server = ServerSocket(0)
        val port: Int = server.localPort
        private lateinit var socket: Socket
        val requests = CopyOnWriteArrayList<Request>()

        @Volatile
        private var handler: (Int, ByteArray) -> List<Reply> = { _, _ -> emptyList() }

        fun answer(h: (Int, ByteArray) -> List<Reply>) {
            handler = h
        }

        fun accepted() {
            socket = server.accept()
            Thread {
                try {
                    val input = DataInputStream(socket.getInputStream())
                    while (true) {
                        val header = ByteArray(11).also { input.readFully(it) }
                        val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                        val body = ByteArray(h.getInt(2)).also { input.readFully(it) }
                        val id = h.getInt(6)
                        val command = h.get(10).toInt() and 0xff
                        requests += Request(id, command, body, header + body)
                        for (reply in handler(command, body)) send(id, reply)
                    }
                } catch (_: Exception) {
                }
            }.apply { isDaemon = true }.start()
        }

        fun event(reply: Reply) = send(-1, reply)

        @Synchronized
        private fun send(id: Int, reply: Reply) {
            val b = ByteBuffer.allocate(12 + reply.body.size).order(ByteOrder.LITTLE_ENDIAN)
                .put(2).put(2).putInt(reply.body.size).put(reply.type.toByte()).put(reply.error.toByte()).putInt(id).put(reply.body)
            socket.getOutputStream().apply { write(b.array()); flush() }
        }

        override fun close() {
            if (::socket.isInitialized) socket.close()
            server.close()
        }
    }

    companion object {
        fun hex(b: ByteArray) = b.joinToString(" ") { "%02x".format(it) }
        fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

        /** [value] as [size] little-endian bytes. */
        fun le(size: Int, value: Int) = ByteArray(size) { (value shr (8 * it)).toByte() }

        fun checkpointInfo(id: Int, start: Int, end: Int, hit: Boolean = false, temporary: Boolean = false) =
            le(4, id) + bytes(if (hit) 1 else 0) + le(2, start) + le(2, end) +
                bytes(1, 1, 4, if (temporary) 1 else 0) + le(4, 0) + le(4, 0) + bytes(0, 0)

        fun bank(id: Int, name: String) = bytes(3 + name.length) + le(2, id) + bytes(name.length) + name.toByteArray()
        fun regInfo(id: Int, bits: Int, name: String) = bytes(3 + name.length, id, bits, name.length) + name.toByteArray()
        fun reg(id: Int, value: Int) = bytes(3, id) + le(2, value)
    }
}
