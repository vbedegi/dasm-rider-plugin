package org.dasm.run

import com.intellij.execution.process.CapturingProcessHandler
import junit.framework.TestCase
import java.io.File
import java.nio.file.Files

/**
 * [DasmListing] on the listing of the sample `main.asm`, produced by dasm in the test.
 * Skipped when dasm is not available (set DASM_EXE, or install it as C:\util\dasm.exe).
 */
class DasmListingTest : TestCase() {
    private val dasm = listOfNotNull(System.getenv("DASM_EXE"), "C:\\util\\dasm.exe").map(::File).firstOrNull { it.isFile }
    private lateinit var dir: File
    private lateinit var main: File
    private lateinit var macros: File
    private lateinit var listing: DasmListing

    override fun setUp() {
        super.setUp()
        dir = Files.createTempDirectory("dasm-lst").toFile()
        if (dasm == null) return
        org.dasm.RealSources.copyTo(dir)
        main = File(dir, "sample/main.asm")
        macros = File(dir, "macros.inc")
        val result = CapturingProcessHandler(DasmCommandLine.build(dasm.path, main, null, "-v0 -p4")).runProcess(60_000)
        assertEquals(0, result.exitCode)
        listing = DasmListing.parse(DasmOutputs.forMain(main).listing.readText(Charsets.ISO_8859_1), main.parentFile)
    }

    override fun tearDown() {
        dir.deleteRecursively()
        super.tearDown()
    }

    private fun at(file: File, line: Int) = listing.addressesOf(file, line)

    /** The main file and every file it includes. */
    private fun sources() = listOf(main, macros, File(dir, "basic.inc"), File(dir, "sample/text.inc"))

    /** Guard: the expected source text is on that line (the test data hasn't moved). */
    private fun line(file: File, number: Int, text: String): Int {
        assertTrue("$file:$number is not '$text'", file.readLines()[number - 1].contains(text))
        return number
    }

    fun testInstructionsAndMacroCalls() {
        if (dasm == null) return println("dasm not found; skipping")
        assertEquals(listOf(0x109f), at(main, line(main, 92, "pushregs")))        // macro call: first expansion address
        assertEquals(listOf(0x10a5), at(main, line(main, 93, "ldy #0")))
        assertEquals(listOf(0x10b2), at(main, line(main, 100, ".done   popregs")))
        assertEquals(listOf(0x10b8), at(main, line(main, 101, "rts")))
    }

    fun testLinesWithoutCodeHaveNoAddress() {
        if (dasm == null) return println("dasm not found; skipping")
        assertEquals(emptyList<Int>(), at(main, line(main, 91, "print_string: subroutine")))
        assertEquals(emptyList<Int>(), at(main, line(main, 90, "; prints the zero-terminated")))
        assertEquals(emptyList<Int>(), at(main, line(main, 9, "ptr          = \$d0")))   // constant
        assertEquals(emptyList<Int>(), at(main, line(main, 37, "mac fill_row")))
        // a constant whose value dasm prints in the byte column
        assertEquals(emptyList<Int>(), at(main, line(main, 162, "font    = font_data")))
        val basic = File(dir, "basic.inc")
        assertEquals(emptyList<Int>(), at(basic, line(basic, 7, "basic_end:")))
        // ALIGN is listed with the address after its padding
        assertEquals(emptyList<Int>(), at(main, line(main, 159, "align 256")))
        // an INCLUDE listed with ???? doesn't give line 1 of the included file an address
        assertEquals(emptyList<Int>(), at(macros, line(macros, 1, "; Macros shared")))
    }

    fun testMacroBodyMapsToEveryExpansion() {
        if (dasm == null) return println("dasm not found; skipping")
        assertEquals(listOf(0x109f, 0x10c8, 0x10fa), at(macros, line(macros, 27, "sta save_a")))
        assertEquals(listOf(0x10a3, 0x10cc, 0x10fe), at(macros, line(macros, 29, "sty save_y")))
        assertEquals(listOf(0x104a, 0x1054, 0x105e), at(main, line(main, 40, ".l01:   sta {1},x")))   // label + instruction in a macro
    }

    /** A macro from an included file, with IF/ELSE: only the assembled branch has addresses. */
    fun testMacroInIncludedFileWithConditional() {
        if (dasm == null) return println("dasm not found; skipping")
        assertEquals(listOf(0x1030, 0x106c), at(macros, line(macros, 11, "clc")))
        assertEquals(emptyList<Int>(), at(macros, line(macros, 16, "lda {1}+1")))   // IF branch not assembled
        assertEquals(listOf(0x1037, 0x1073), at(macros, line(macros, 20, "bcc .done")))      // ELSE branch
    }

    fun testRepeatBodyHasOneAddressPerIteration() {
        if (dasm == null) return println("dasm not found; skipping")
        val addresses = at(main, line(main, 167, "dc.b 0"))
        assertEquals(0x100, addresses.size)
        assertEquals(0x1240, addresses.first())
        assertEquals(0x133f, addresses.last())
    }

    /**
     * For every global label whose next code line is an instruction, that line's address is the label's value
     * in the symbol file.
     */
    fun testCrossCheckWithSymbolFile() {
        if (dasm == null) return println("dasm not found; skipping")
        val symbols = DasmViceLabels.parse(DasmOutputs.forMain(main).symbols.readText()).associate { it.name to it.value }
        val label = Regex("""^([A-Za-z_][\w.]*):?(?:\s+(\S+))?""")
        val mnemonics = org.dasm.lexer.DasmKeywords.MNEMONICS
        var checked = 0
        for (file in sources()) {
            val lines = file.readLines()
            lines.forEachIndexed { i, text ->
                val m = label.find(text) ?: return@forEachIndexed
                val value = symbols[m.groupValues[1]] ?: return@forEachIndexed
                // the instruction: on the label's line, or the next line that is not blank or a comment
                val sameLine = m.groupValues[2].takeIf { it.isNotEmpty() && !it.startsWith(";") && it.lowercase() != "subroutine" }
                val codeLine = if (sameLine != null) i else
                    (i + 1 until lines.size).firstOrNull { lines[it].isNotBlank() && !lines[it].trim().startsWith(";") } ?: return@forEachIndexed
                val word = (if (sameLine != null) sameLine else lines[codeLine].trim().split(Regex("\\s+"))[0]).lowercase()
                val generatesCode = word in mnemonics || word.removePrefix(".") in setOf("dc.b", "dc.w", "byte", "word", "hex")
                if (!generatesCode || lines[codeLine].isNotEmpty() && !lines[codeLine][0].isWhitespace() && codeLine != i) return@forEachIndexed
                assertTrue("${file.name}:${i + 1} '$text' = ${"%04x".format(value)}, line ${codeLine + 1} has ${at(file, codeLine + 1)}", value in at(file, codeLine + 1))
                checked++
            }
        }
        println("DASM-LISTING-CHECKED $checked")
        assertTrue("too few labels checked: $checked", checked >= 8)
    }

    // ---- address → line

    private fun src(file: File, line: Int) = DasmListing.SourceLine(file.canonicalFile, line)

    fun testOriginOfPlainInstruction() {
        if (dasm == null) return println("dasm not found; skipping")
        val origin = listing.originAt(0x10a5)!!
        assertEquals(src(main, line(main, 93, "ldy #0")), origin.line)
        assertEquals(emptyList<DasmListing.SourceLine>(), origin.calls)
        assertEquals(src(main, line(main, 101, "rts")), listing.originAt(0x10b8)!!.line)
    }

    /** Inside an expansion: the macro body line, plus the call line it came from. */
    fun testOriginInsideMacroExpansion() {
        if (dasm == null) return println("dasm not found; skipping")
        // a macro defined in an included file, called from main.asm
        val body = src(macros, line(macros, 27, "sta save_a"))
        assertEquals(DasmListing.Origin(body, listOf(src(main, line(main, 92, "pushregs")))), listing.originAt(0x109f))
        assertEquals(DasmListing.Origin(body, listOf(src(main, line(main, 144, "pushregs")))), listing.originAt(0x10fa))
        // a macro defined in main.asm
        val local = listing.originAt(0x104a)!!
        assertEquals(src(main, line(main, 40, ".l01:")), local.line)
        assertEquals(listOf(src(main, line(main, 61, "fill_row SCREEN"))), local.calls)
    }

    fun testOriginOfRepeatBody() {
        if (dasm == null) return println("dasm not found; skipping")
        val repeat = src(main, line(main, 167, "dc.b 0"))
        assertEquals(repeat, listing.originAt(0x1240)!!.line)
        assertEquals(repeat, listing.originAt(0x133f)!!.line)
    }

    /** No line starts there: ROM, outside the program, the middle of an instruction. */
    fun testNoOrigin() {
        if (dasm == null) return println("dasm not found; skipping")
        assertNull(listing.originAt(0xd90a))
        assertNull(listing.originAt(0xfffe))
        assertNull(listing.originAt(0x10a6))   // second byte of ldy #0
    }

    /**
     * Round trip over every line of every source file: each address of a line maps back to that line, or, for a
     * macro call line, to a body line expanded from that call.
     */
    fun testEveryAddressMapsBackToItsLine() {
        if (dasm == null) return println("dasm not found; skipping")
        var checked = 0
        val problems = mutableListOf<String>()
        for (file in sources()) {
            for (number in 1..file.readLines().size) {
                for (address in at(file, number)) {
                    val origin = listing.originAt(address)
                    val here = src(file, number)
                    if (origin == null || origin.line != here && here !in origin.calls) {
                        problems += "${file.name}:$number $%04x -> $origin".format(address)
                    }
                    checked++
                }
            }
        }
        println("DASM-LISTING-ROUNDTRIP $checked")
        assertTrue(problems.take(20).joinToString("\n"), problems.isEmpty())
        assertTrue("too few addresses checked: $checked", checked > 300)
    }

    // ---- small programs for listing cases main.asm doesn't have

    /**
     * Assembles [files] (name → source lines, tab-indented) in a fresh directory; the first file is the main one.
     * A label `end` is appended to the main file: dasm's `-s` crashes on a program without symbols.
     */
    private fun assemble(vararg files: Pair<String, List<String>>): Pair<File, DasmListing> {
        val d = File(dir, "small").apply { mkdirs() }
        files.forEachIndexed { i, (name, lines) ->
            File(d, name).writeText((if (i == 0) lines + "end" else lines).joinToString("\n", postfix = "\n"))
        }
        val main = File(d, files[0].first)
        val result = CapturingProcessHandler(DasmCommandLine.build(dasm!!.path, main, null, "-v0")).runProcess(60_000)
        assertEquals(result.stdout + result.stderr, 0, result.exitCode)
        return d to DasmListing.parse(DasmOutputs.forMain(main).listing.readText(Charsets.ISO_8859_1), d)
    }

    /**
     * dasm lists an INCLUDE line (line number 0) after the included file's FILE marker; it is a line of the
     * including file. Cases: a macro call right after an INCLUDE, and a macro call on line 1 of an included file.
     */
    fun testIncludeLineBelongsToTheIncludingFile() {
        if (dasm == null) return println("dasm not found; skipping")
        val (d, l) = assemble(
            "a.asm" to listOf("\tprocessor 6502", "\torg \$1000", "\tinclude \"m.inc\"", "\ttwice", "\tnop", "\tinclude \"c.inc\"", "\tlda #1"),
            "m.inc" to listOf("\tmac twice", "\tinx", "\tinx", "\tendm"),
            "c.inc" to listOf("\ttwice", "\tdex"),
        )
        val a = File(d, "a.asm"); val c = File(d, "c.inc")
        assertEquals(listOf(0x1000), l.addressesOf(a, 4))
        assertEquals(listOf(0x1002), l.addressesOf(a, 5))
        assertEquals(listOf(0x1003), l.addressesOf(c, 1))
        assertEquals(listOf(0x1005), l.addressesOf(c, 2))
        assertEquals(listOf(0x1006), l.addressesOf(a, 7))
        assertEquals(emptyList<Int>(), l.addressesOf(a, 3))
        assertEquals(DasmListing.SourceLine(c.canonicalFile, 2), l.originAt(0x1005)!!.line)
    }

    /**
     * dasm lists MEXIT with the call's line number; the expansion ends there, so the lines after the call are
     * top-level lines even when their numbers fall within the macro body's length. A MEXIT skipped by IF doesn't
     * end it.
     */
    fun testMexitEndsTheExpansion() {
        if (dasm == null) return println("dasm not found; skipping")
        val (d, l) = assemble(
            "a.asm" to listOf("\tprocessor 6502", "\torg \$1000", "\tinclude \"m.inc\"", "\tearly 1", "\tlda #2", "\tsta \$10", "\tearly 0", "\trts"),
            "m.inc" to listOf("\tmac early", "\tinx", "\tif {1}", "\tmexit", "\tendif", "\tiny", "\tnop", "\tnop", "\tnop", "\tendm"),
        )
        val a = File(d, "a.asm"); val m = File(d, "m.inc")
        assertEquals(listOf(0x1000), l.addressesOf(a, 4))
        assertEquals(listOf(0x1001), l.addressesOf(a, 5))
        assertEquals(listOf(0x1003), l.addressesOf(a, 6))
        assertEquals(listOf(0x1005), l.addressesOf(a, 7))
        assertEquals(listOf(0x1006), l.addressesOf(m, 6))           // iny, only in the second expansion
        assertEquals(listOf(0x100a), l.addressesOf(a, 8))
        assertEquals(DasmListing.Origin(DasmListing.SourceLine(a.canonicalFile, 5), emptyList()), l.originAt(0x1001))
    }

    /** A macro call that produces no code has no address (a breakpoint there would stop on the next line). */
    fun testMacroCallWithoutCodeHasNoAddress() {
        if (dasm == null) return println("dasm not found; skipping")
        val (d, l) = assemble(
            "a.asm" to listOf("\tprocessor 6502", "\torg \$1000", "\tmac empty", "\tif {1}", "\tnop", "\tendif", "\tendm", "\tempty 0", "\trts", "\tempty 1"),
        )
        val a = File(d, "a.asm")
        assertEquals(emptyList<Int>(), l.addressesOf(a, 8))
        assertEquals(listOf(0x1000), l.addressesOf(a, 9))
        assertEquals(listOf(0x1001), l.addressesOf(a, 10))
    }

    /** A macro call with a label in front (global, local with colon, dollar label) is still a macro call. */
    fun testMacroCallWithLabel() {
        if (dasm == null) return println("dasm not found; skipping")
        val (d, l) = assemble(
            "a.asm" to listOf(
                "\tprocessor 6502", "\tmac twice", "\tinx", "\tinx", "\tendm", "\torg \$1000",
                "start\ttwice", "\tsubroutine", ".l1:\ttwice", "1\$\ttwice", "\trts",
            ),
        )
        val a = File(d, "a.asm")
        assertEquals(listOf(0x1000), l.addressesOf(a, 7))
        assertEquals(listOf(0x1002), l.addressesOf(a, 9))
        assertEquals(listOf(0x1004), l.addressesOf(a, 10))
        assertEquals(listOf(0x1000, 0x1002, 0x1004), l.addressesOf(a, 3))
        assertEquals(listOf(0x1001, 0x1003, 0x1005), l.addressesOf(a, 4))
        assertEquals(listOf(0x1006), l.addressesOf(a, 11))
        assertEquals(emptyList<Int>(), l.addressesOf(a, 1))     // not the expansion's first body line
        assertEquals(DasmListing.Origin(DasmListing.SourceLine(a.canonicalFile, 3), listOf(DasmListing.SourceLine(a.canonicalFile, 9))), l.originAt(0x1002))
    }

    /** Every instruction line of main.asm outside macro definitions has an address. */
    fun testEveryInstructionLineOfMainHasAnAddress() {
        if (dasm == null) return println("dasm not found; skipping")
        val mnemonics = org.dasm.lexer.DasmKeywords.MNEMONICS
        val missing = mutableListOf<String>()
        var inMacro = false
        main.readLines().forEachIndexed { i, text ->
            val words = text.substringBefore(';').trim().split(Regex("\\s+"))
            val indented = text.isNotEmpty() && text[0].isWhitespace()
            val first = if (indented) words.firstOrNull() else words.getOrNull(1)
            when (first?.lowercase()) {
                "mac", "macro" -> inMacro = true
                "endm" -> inMacro = false
            }
            if (!inMacro && first != null && first.lowercase() in mnemonics && at(main, i + 1).isEmpty()) {
                missing += "${i + 1}: $text"
            }
        }
        assertTrue(missing.joinToString("\n"), missing.isEmpty())
    }
}
