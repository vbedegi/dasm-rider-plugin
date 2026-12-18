package org.dasm.cycles

import com.intellij.execution.process.CapturingProcessHandler
import junit.framework.TestCase
import org.dasm.run.DasmCommandLine
import org.dasm.run.DasmListing
import org.dasm.run.DasmOutputs
import java.io.File
import java.nio.file.Files

/** [DasmLineCycles] on listings made by dasm in the test; skipped without dasm (set DASM_EXE). */
class DasmLineCyclesTest : TestCase() {
    private val dasm = listOfNotNull(System.getenv("DASM_EXE"), "C:\\util\\dasm.exe").map(::File).firstOrNull { it.isFile }
    private lateinit var dir: File

    override fun setUp() {
        super.setUp()
        dir = Files.createTempDirectory("dasm-cycles").toFile()
    }

    override fun tearDown() {
        dir.deleteRecursively()
        super.tearDown()
    }

    private val program = listOf(
        "\tprocessor 6502",
        "\tmac twice",
        "\tinx",
        "\tendm",
        "\torg \$1010",
        "start\tlda #1",
        "\tlda \$d0",
        "\tlda \$1234,x",
        "\tlda \$1200,x",
        "\tlda (\$d0),y",
        "\tsta \$1234,x",
        ".loop:\tdex",
        "\tbne .loop",
        "\tdc.b \$a9,\$05",
        "\ttwice",
        "\ttwice",
        "\tlda \$d0 ; a comment",
        "\torg \$10fc",
        "back\tldx #1",
        "\tbne back",
        "\tjmp start",
        "end",
    )

    private fun assemble(): Pair<File, DasmListing> {
        val main = File(dir, "a.asm").apply { writeText(program.joinToString("\n", postfix = "\n")) }
        val result = CapturingProcessHandler(DasmCommandLine.build(dasm!!.path, main, null, "-v0")).runProcess(60_000)
        assertEquals(result.stdout + result.stderr, 0, result.exitCode)
        return main to DasmListing.parse(DasmOutputs.forMain(main).listing.readText(Charsets.ISO_8859_1), dir)
    }

    private fun lineOf(text: String) = program.indexOf(text) + 1

    fun testCyclesPerLine() {
        if (dasm == null) return println("dasm not found; skipping")
        val (main, listing) = assemble()
        fun cycles(text: String) = DasmLineCycles.of(listing, main, lineOf(text), text)?.cycles?.text
        assertEquals("2", cycles("start\tlda #1"))
        assertEquals("3", cycles("\tlda \$d0"))
        assertEquals("4-5", cycles("\tlda \$1234,x"))
        assertEquals("4", cycles("\tlda \$1200,x"))
        assertEquals("5-6", cycles("\tlda (\$d0),y"))
        assertEquals("5", cycles("\tsta \$1234,x"))
        assertEquals("2", cycles(".loop:\tdex"))
        assertEquals("2/3", cycles("\tbne .loop"))
        assertEquals("2/4", cycles("\tbne back"))          // $10fe → next $1100, target $10fc
        assertEquals("3", cycles("\tjmp start"))
        assertNull("data", cycles("\tdc.b \$a9,\$05"))
        assertNull("macro call", cycles("\ttwice"))
        assertNull("no code", cycles("\torg \$1010"))
    }

    fun testMacroBodyLineAssembledTwice() {
        if (dasm == null) return println("dasm not found; skipping")
        val (main, listing) = assemble()
        val inx = DasmLineCycles.of(listing, main, 3, "\tinx")!!
        assertEquals("2", inx.cycles.text)
        assertEquals(2, inx.count)
    }

    /** An edited line has no count until the next build; spacing and comments don't matter. */
    fun testEditedLine() {
        if (dasm == null) return println("dasm not found; skipping")
        val (main, listing) = assemble()
        val line = lineOf("\tlda \$d0 ; a comment")
        assertEquals("3", DasmLineCycles.of(listing, main, line, "   lda   \$d0")?.cycles?.text)
        assertEquals("3", DasmLineCycles.of(listing, main, line, "\tlda \$d0 ; another comment")?.cycles?.text)
        assertNull(DasmLineCycles.of(listing, main, line, "\tlda \$d0,x"))
        assertNull(DasmLineCycles.of(listing, main, line, "\tlda \$d1"))
    }

    fun testSelectionTotal() {
        if (dasm == null) return println("dasm not found; skipping")
        val (main, listing) = assemble()
        val from = lineOf("start\tlda #1")
        val to = lineOf("\ttwice")
        val total = DasmLineCycles.total(listing, main, (from..to).associateWith { program[it - 1] })
        // lda #1 2, lda zp 3, lda abs,x 4-5, lda $1200,x 4, lda (zp),y 5-6, sta abs,x 5, dex 2, bne 2/3
        assertEquals(8, total.instructions.size)
        assertEquals(27, total.min)
        assertEquals(30, total.max)
        assertTrue(total.branches)
        assertEquals(2, total.notCounted)                 // dc.b and the macro call
    }

    /** Every instruction line of the real program gets a count from its own listing: the text check holds there. */
    fun testEveryInstructionOfTheRealProgram() {
        if (dasm == null) return println("dasm not found; skipping")
        org.dasm.RealSources.copyTo(dir)
        val main = File(dir, "sample/main.asm")
        val result = CapturingProcessHandler(DasmCommandLine.build(dasm.path, main, null, "-v0")).runProcess(60_000)
        assertEquals(0, result.exitCode)
        val listing = DasmListing.parse(DasmOutputs.forMain(main).listing.readText(Charsets.ISO_8859_1), main.parentFile)
        val data = Regex("""^\s*(?:\S+\s+)?\.?(?:dc|byte|word|long|hex|ds|dv|incbin)(?:\.\w+)?\b""", RegexOption.IGNORE_CASE)
        var counted = 0
        for (file in listOf(main, File(dir, "macros.inc"))) {
            file.readLines().forEachIndexed { i, text ->
                if (listing.codeOf(file, i + 1).isEmpty() || data.containsMatchIn(text)) return@forEachIndexed
                assertNotNull("${file.name}:${i + 1} '$text'", DasmLineCycles.of(listing, file, i + 1, text))
                counted++
            }
        }
        assertTrue("counted $counted", counted > 60)
    }
}
