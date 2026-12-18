package org.dasm.run

import com.intellij.execution.process.CapturingProcessHandler
import junit.framework.TestCase
import java.io.File
import java.nio.file.Files

class DasmViceLabelsTest : TestCase() {
    private val sample = listOf(
        "--- Symbol List (sorted by symbol)",
        "1.l02                    28a8              (R )",
        "10.l01                   2e2b              (R )",
        "12.l01                   2e05              (R )",
        "3\$1\$                     2e30",
        "irqmain                  2dfd              (R )",
        "render_row               28a0              (R )",
        "d0                       00d0              (R )",
        "SCREEN.X                 2000",
        "nowhere                  0000 ????         (R )",
        "9.early                  0010",
        "--- End of Symbol List.",
    ).joinToString("\r\n", postfix = "\r\n")

    fun testConversion() {
        assertEquals(
            listOf(
                "al C:0010 .early", // local below every global: no owner
                "al C:00d0 .d0",
                "al C:2000 .SCREEN_X", // "." is not allowed inside a VICE label
                "al C:28a0 .render_row",
                "al C:28a8 .render_row_l02", // local: owner is the nearest global below it
                "al C:2dfd .irqmain",
                "al C:2e05 .irqmain_l01",
                "al C:2e2b .irqmain_l01_2", // second .l01 under the same owner
                "al C:2e30 .irqmain_1d", // dollar label 1$
            ),
            DasmViceLabels.toViceCommands(DasmViceLabels.parse(sample)),
        )
    }

    fun testUnresolvedSymbolsAreSkipped() {
        assertTrue(DasmViceLabels.parse(sample).none { it.name == "nowhere" })
    }

    fun testNameStartingWithDigitGetsPrefix() {
        // dollar label `1$` with no global below it: "1d" would start with a digit
        val out = DasmViceLabels.toViceCommands(listOf(DasmViceLabels.Symbol("5\$1\$", 0x10)))
        assertEquals(listOf("al C:0010 .L1d"), out)
    }

    /** The symbol file of the sample program converts to names VICE accepts (checked with VICE 3.9). */
    fun testRealSymbolFile() {
        val dasm = listOfNotNull(System.getenv("DASM_EXE"), "C:\\util\\dasm.exe").map(::File).firstOrNull { it.isFile }
            ?: return println("dasm not found; skipping")
        val dir = Files.createTempDirectory("dasm-vice").toFile()
        try {
            org.dasm.RealSources.copyTo(dir)
            val main = File(dir, "sample/main.asm")
            val result = CapturingProcessHandler(DasmCommandLine.build(dasm.path, main, null, "-v0 -p4")).runProcess(60_000)
            assertEquals(0, result.exitCode)
            val lines = DasmViceLabels.convert(DasmOutputs.forMain(main).symbols.readText()).trimEnd().lines()
            val valid = Regex("^al C:[0-9a-f]{4} \\.[A-Za-z][A-Za-z0-9_]*$")
            assertTrue(lines.filterNot { valid.matches(it) }.joinToString("\n"), lines.all { valid.matches(it) })
            val names = lines.map { it.substringAfter(" .") }
            assertEquals("duplicate names", names.size, names.toSet().size)
            assertTrue(lines.contains("al C:109f .print_string"))
            assertTrue(lines.contains("al C:10a7 .print_string_loop"))
            assertTrue(lines.size > 40)
        } finally {
            dir.deleteRecursively()
        }
    }
}
