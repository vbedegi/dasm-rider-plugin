package org.dasm.debug.vice

import com.intellij.execution.process.CapturingProcessHandler
import junit.framework.TestCase
import org.dasm.run.DasmCommandLine
import org.dasm.run.DasmEmulatorLaunch
import org.dasm.run.DasmListing
import org.dasm.run.DasmOutputs
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * [ViceMonitorClient] against the real VICE xplus4 and the sample `main.asm`. Opens a VICE window for a few seconds.
 * Skipped unless both VICE_EXE (xplus4.exe) and DASM_EXE are set.
 */
class ViceMonitorRealTest : TestCase() {
    private val vice = System.getenv("VICE_EXE")?.let(::File)?.takeIf { it.isFile }
    private val dasm = System.getenv("DASM_EXE")?.let(::File)?.takeIf { it.isFile }

    fun testBreakStepAndStepOutOnRealProgram() {
        if (vice == null || dasm == null) return println("VICE_EXE or DASM_EXE not set; skipping")
        val dir = Files.createTempDirectory("dasm-vice").toFile()
        var process: Process? = null
        var client: ViceMonitorClient? = null
        try {
            org.dasm.RealSources.copyTo(dir)
            val main = File(dir, "sample/main.asm")
            val build = CapturingProcessHandler(DasmCommandLine.build(dasm.path, main, null, "-v0 -p4")).runProcess(60_000)
            assertEquals(0, build.exitCode)
            val outputs = DasmOutputs.forMain(main)
            val listing = DasmListing.parse(outputs.listing.readText(Charsets.ISO_8859_1), main.parentFile)
            fun addressOf(line: Int, text: String): Int {
                assertTrue(main.readLines()[line - 1].contains(text))
                return listing.addressesOf(main, line).single()
            }
            val jsrShow = addressOf(68, "jsr show_counter")
            val afterJsr = addressOf(69, "inc ticks")
            val showCounter = listing.addressesOf(main, 114).firstOrNull() ?: error("show_counter body not found")

            val port = ServerSocket(0).use { it.localPort }
            // As the debugger starts it: labels for VICE's own monitor through -moncommands, plus the binary monitor.
            val viceFiles = DasmEmulatorLaunch.writeViceFiles(main, "")
            process = ProcessBuilder(vice.path, "-moncommands", viceFiles.commands.absolutePath,
                "-binarymonitor", "-binarymonitoraddress", "ip4://127.0.0.1:$port")
                .redirectErrorStream(true).redirectOutput(File(dir, "vice.log")).start()
            process.outputStream.close()

            val events = LinkedBlockingQueue<ViceEvent>()
            client = ViceMonitorClient.connect(port, 20_000, { process.isAlive }, onEvent = { events.put(it) })
            fun stopped(): Int {
                while (true) {
                    val e = events.poll(30, TimeUnit.SECONDS) ?: error("VICE didn't stop")
                    if (e is ViceEvent.Stopped) return e.pc
                }
            }

            assertTrue(client.version().startsWith("3."))
            assertEquals(1, client.banks()["ram"])
            assertTrue(client.registerNames.values.containsAll(listOf("PC", "A", "X", "Y", "SP", "FL")))
            events.clear()

            // Breakpoint before autostart; it survives the autostart.
            val cp = client.setCheckpoint(jsrShow)
            client.autostart(outputs.program.absolutePath)
            assertEquals(jsrShow, stopped())
            assertEquals(jsrShow, client.registers()["PC"])

            // Step over a JSR: one step.
            client.stepInstructions(1, stepOver = true)
            assertEquals(afterJsr, stopped())

            // Into show_counter, then step out: back after the JSR.
            client.deleteCheckpoint(cp.id)
            val inside = client.setCheckpoint(showCounter)
            client.resume()
            assertEquals(showCounter, stopped())
            client.deleteCheckpoint(inside.id)
            client.stepOut()
            assertEquals(afterJsr, stopped())

            assertEquals(16, client.readMemory(0x00, 0x0f, bank = 1).size)
            client.quit()
            assertTrue(process.waitFor(10, TimeUnit.SECONDS))
        } finally {
            client?.close()
            process?.takeIf { it.isAlive }?.destroyForcibly()
            dir.deleteRecursively()
        }
    }
}
