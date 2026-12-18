package org.dasm.run

import com.intellij.execution.process.CapturingProcessHandler
import junit.framework.TestCase
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Runs the real dasm through [DasmCommandLine]. Skipped when dasm is not available
 * (set DASM_EXE, or install it as C:\util\dasm.exe).
 */
class DasmBuildTest : TestCase() {
    private val dasm = listOfNotNull(System.getenv("DASM_EXE"), "C:\\util\\dasm.exe").map(::File).firstOrNull { it.isFile }
    private lateinit var dir: File

    override fun setUp() {
        super.setUp()
        dir = Files.createTempDirectory("dasm-build").toFile()
    }

    override fun tearDown() {
        dir.deleteRecursively()
        super.tearDown()
    }

    /** Same binary as running dasm by hand with the same options; listing and symbol file next to it. */
    fun testBuildMatchesManualRun() {
        if (dasm == null) return println("dasm not found; skipping")
        org.dasm.RealSources.copyTo(dir)
        val main = File(dir, "sample/main.asm")

        val cmd = DasmCommandLine.build(dasm.path, main, null, "-v0 -p4")
        val output = CapturingProcessHandler(cmd).runProcess(60_000)
        assertEquals("dasm failed:\n${output.stdout}${output.stderr}", 0, output.exitCode)

        val manual = ProcessBuilder(dasm.path, "main.asm", "-omanual.prg", "-v0", "-p4")
            .directory(main.parentFile).redirectErrorStream(true).start()
        assertTrue(manual.waitFor(60, TimeUnit.SECONDS))
        assertEquals(0, manual.exitValue())

        val outputs = DasmOutputs.forMain(main)
        assertTrue("program differs from a manual build", outputs.program.readBytes().contentEquals(File(main.parentFile, "manual.prg").readBytes()))
        assertTrue("no listing", outputs.listing.length() > 0)
        assertTrue("no symbol file", outputs.symbols.readText().contains("print_string"))
    }

    /** A broken source fails with GNU-format errors (`file:line: error:`) that the console filter links. */
    fun testBrokenSourceReportsGnuErrors() {
        if (dasm == null) return println("dasm not found; skipping")
        File(dir, "sub").mkdirs()
        File(dir, "main.asm").writeText("\tprocessor 6502\n\torg \$1000\nstart\tlda #1\n\tbogus 1\n\tinclude \"sub/inc.asm\"\n")
        File(dir, "sub/inc.asm").writeText("\tlda (\n")

        val output = CapturingProcessHandler(DasmCommandLine.build(dasm.path, File(dir, "main.asm"), null, "")).runProcess(60_000)
        assertTrue(output.exitCode != 0)
        val text = output.stdout + output.stderr
        assertTrue(text, text.contains("main.asm:4: error:"))
        assertTrue(text, text.contains("sub/inc.asm:1: error:"))
    }
}
