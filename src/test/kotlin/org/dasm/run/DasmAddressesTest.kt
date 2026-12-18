package org.dasm.run

import com.intellij.execution.process.CapturingProcessHandler
import junit.framework.TestCase
import java.io.File
import java.nio.file.Files

/** Go to address and the gutter's address text; the listing parts run dasm (set DASM_EXE), skipped without it. */
class DasmAddressesTest : TestCase() {
    private val dasm = listOfNotNull(System.getenv("DASM_EXE"), "C:\\util\\dasm.exe").map(::File).firstOrNull { it.isFile }

    fun testParse() {
        assertEquals(0x1067, DasmGoToAddress.parse("1067"))
        assertEquals(0x1067, DasmGoToAddress.parse(" \$1067 "))
        assertEquals(0x1067, DasmGoToAddress.parse("0x1067"))
        assertEquals(0xc0de, DasmGoToAddress.parse("C0DE"))
        assertEquals(4199, DasmGoToAddress.parse("#4199"))
        assertEquals(5, DasmGoToAddress.parse("%101"))
        assertNull(DasmGoToAddress.parse("10000"))
        assertNull(DasmGoToAddress.parse("start"))
        assertNull(DasmGoToAddress.parse(""))
    }

    /** On the sample program: see DasmListingTest for its addresses. */
    fun testOriginAndGutterText() {
        if (dasm == null) return println("dasm not found; skipping")
        val dir = Files.createTempDirectory("dasm-addr").toFile()
        try {
            org.dasm.RealSources.copyTo(dir)
            val main = File(dir, "sample/main.asm")
            val macros = File(dir, "macros.inc")
            val result = CapturingProcessHandler(DasmCommandLine.build(dasm.path, main, null, "-v0 -p4")).runProcess(60_000)
            assertEquals(0, result.exitCode)
            val listing = DasmListing.parse(DasmOutputs.forMain(main).listing.readText(Charsets.ISO_8859_1), main.parentFile)
            fun at(file: File, line: Int) = DasmListing.SourceLine(file.canonicalFile, line)

            assertEquals(at(main, 93), DasmGoToAddress.origin(listing, 0x10a5)?.line)       // ldy #0
            assertEquals(at(main, 93), DasmGoToAddress.origin(listing, 0x10a6)?.line)       // its operand
            val inMacro = DasmGoToAddress.origin(listing, 0x109f)!!                           // pushregs in print_string
            assertEquals(at(macros, 27), inMacro.line)
            assertEquals(listOf(at(main, 92)), inMacro.calls)
            assertNull(DasmGoToAddress.origin(listing, 0xd000))                              // outside the program

            assertEquals("10a5", DasmAddressText.of(listing, main, 93))
            assertEquals("1240+", DasmAddressText.of(listing, main, 167))                    // repeat body
            assertEquals("109f+", DasmAddressText.of(listing, macros, 27))                   // macro body, 3 expansions
            assertNull(DasmAddressText.of(listing, main, 90))                                // comment
        } finally {
            dir.deleteRecursively()
        }
    }
}
