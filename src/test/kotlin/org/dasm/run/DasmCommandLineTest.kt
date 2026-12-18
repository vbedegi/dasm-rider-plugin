package org.dasm.run

import junit.framework.TestCase
import java.io.File
import java.nio.file.Files

class DasmCommandLineTest : TestCase() {
    private lateinit var dir: File

    override fun setUp() {
        super.setUp()
        dir = Files.createTempDirectory("dasm-cmd").toFile()
        File(dir, "sample").mkdirs()
    }

    override fun tearDown() {
        dir.deleteRecursively()
        super.tearDown()
    }

    fun testDefaultsLikeAHandWrittenCommand() {
        val main = File(dir, "sample/main.asm")
        val cmd = DasmCommandLine.build("dasm", main, null, "-v3 -p4 -Ddemo=0")
        assertEquals(
            listOf("main.asm", "-omain.prg", "-lmain.lst", "-smain.sym", "-E2", "-v3", "-p4", "-Ddemo=0"),
            cmd.parametersList.list,
        )
        assertEquals("dasm", cmd.exePath)
        assertEquals(File(dir, "sample").absoluteFile, cmd.workDirectory.absoluteFile)
    }

    fun testUserErrorFormatWins() {
        val cmd = DasmCommandLine.build("dasm", File(dir, "sample/main.asm"), null, "-E0")
        assertFalse(cmd.parametersList.list.contains("-E2"))
        assertTrue(cmd.parametersList.list.contains("-E0"))
    }

    fun testOtherWorkingDirectoryGetsRelativePaths() {
        val cmd = DasmCommandLine.build("dasm", File(dir, "sample/main.asm"), dir, "")
        val sep = File.separator
        assertEquals(
            listOf("sample${sep}main.asm", "-osample${sep}main.prg", "-lsample${sep}main.lst", "-ssample${sep}main.sym", "-E2"),
            cmd.parametersList.list,
        )
    }

    fun testOutputsOutsideWorkingDirectoryAreAbsolute() {
        val other = File(dir, "elsewhere").apply { mkdirs() }
        val cmd = DasmCommandLine.build("dasm", File(dir, "sample/main.asm"), other, "")
        assertEquals(File(dir, "sample/main.prg").absolutePath, cmd.parametersList.list[1].removePrefix("-o"))
    }

    fun testQuotedOptions() {
        val cmd = DasmCommandLine.build("dasm", File(dir, "sample/main.asm"), null, "-Dname=1 \"-Iinc dir\"")
        assertEquals(listOf("-Dname=1", "-Iinc dir"), cmd.parametersList.list.takeLast(2))
    }

    fun testOutputsNextToSource() {
        val outputs = DasmOutputs.forMain(File(dir, "sample/main.asm"))
        assertEquals(File(dir, "sample/main.prg").absoluteFile, outputs.program)
        assertEquals(File(dir, "sample/main.lst").absoluteFile, outputs.listing)
        assertEquals(File(dir, "sample/main.sym").absoluteFile, outputs.symbols)
    }

    fun testMissingExecutableIsReported() {
        val (exe, problem) = DasmCommandLine.resolveExecutable(File(dir, "nope/dasm.exe").path, null)
        assertNull(exe)
        assertTrue(problem!!, problem.contains("dasm not found"))
    }

    fun testExistingExecutableIsUsed() {
        val fake = File(dir, "dasm.exe").apply { writeText("") }
        assertEquals(fake.path, DasmCommandLine.resolveExecutable(fake.path, "ignored").first)
        assertEquals(fake.path, DasmCommandLine.resolveExecutable("", fake.path).first)
    }
}
