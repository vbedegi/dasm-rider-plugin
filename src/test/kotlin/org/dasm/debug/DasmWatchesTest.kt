package org.dasm.debug

import junit.framework.TestCase
import org.dasm.debug.DasmCallStack.Caller
import org.dasm.debug.DasmCallStack.Kind

class DasmWatchesTest : TestCase() {
    // Shaped like a dasm symbol file.
    private val symbols = DasmSymbols.parse(
        """
        --- Symbol List (sorted by symbol)
        10.l01                   2e2b              (R )
        12.l01                   2e05              (R )
        5.l01                    2c5d              (R )
        3${'$'}1${'$'}                     2c60              (R )
        frame_counter            00e3              (R )
        irqinit                  2c4b              (R )
        irqmain                  2dfd              (R )
        render_frame             2874              (R )
        ROW_COUNT                001a              (R )
        unresolved               ????              (R )
        --- End of Symbol List.
        """.trimIndent(),
    )

    fun testGlobals() {
        assertEquals(0xe3, symbols.resolve("frame_counter", 0x2864))
        assertEquals(0x1a, symbols.resolve("ROW_COUNT", 0x2864))
        assertNull(symbols.resolve("unresolved", 0x2864))
        assertNull(symbols.resolve("Frame_Counter", 0x2864))   // case-sensitive, like dasm
    }

    fun testLocalsResolveInThePcScope() {
        // in irqmain both 2e05 (a macro's local) and 2e2b are in scope: the one closest to the PC
        assertEquals(0x2e05, symbols.resolve(".l01", 0x2e08))
        assertEquals(0x2e2b, symbols.resolve(".l01", 0x2e27))
        assertEquals(0x2c5d, symbols.resolve(".l01", 0x2c55))   // in irqinit
        assertEquals(0x2c60, symbols.resolve("1$", 0x2c50))     // a dollar label, the only one
    }

    private fun parse(text: String) = DasmWatch.parse(text) { symbols.resolve(it, 0x2864) }

    fun testExpressions() {
        assertEquals(DasmWatch(0xe3, null), parse("frame_counter"))
        assertEquals(DasmWatch(0xff00, 32), parse("\$ff00,32"))
        assertEquals(DasmWatch(0xff00, 32), parse(" 0xff00 , \$20 "))
        assertEquals(DasmWatch(0x2dfe, null), parse("irqmain+1"))
        assertEquals(DasmWatch(0x2dfd + 0x1a - 2, 4), parse("irqmain + ROW_COUNT - 2, 4"))
        assertEquals(DasmWatch(10, null), parse("%1010"))
        assertEquals(DasmWatch(1000, null), parse("1000"))
    }

    fun testBadExpressions() {
        for (bad in listOf("", "nosuch", "irqmain+", "\$ff00,0", "\$ff00,5000", "irqmain irqmain", "a*b")) {
            try {
                parse(bad)
                fail("no error for '$bad'")
            } catch (e: IllegalArgumentException) {
                assertNotNull(e.message)
            }
        }
    }

    // ---- call stack

    /** Stack bytes from [sp]+1 up: the given bytes, the rest zero. */
    private fun stack(sp: Int, vararg bytes: Int) = ByteArray(0x100).also { s -> bytes.forEachIndexed { i, b -> s[sp + 1 + i] = b.toByte() } }

    private val code = setOf(0x286c, 0x2864, 0x2c00, 0x2900)
    private val jsrs = setOf(0x286c, 0x2900)
    private fun guess(sp: Int, stack: ByteArray) =
        DasmCallStack.guess(stack, sp, { it in code }) { if (it in jsrs) 0x20 else 0xea }

    fun testJsrReturnAddresses() {
        // jsr at $2900 called from inside a routine that jsr at $286c called: return addresses $2902, $286e
        val s = stack(0xf2, 0x02, 0x29, 0x6e, 0x28)
        assertEquals(listOf(Caller(Kind.JSR, 0x2900), Caller(Kind.JSR, 0x286c)), guess(0xf2, s))
    }

    fun testInterruptFrameAndSkippedBytes() {
        // a pushed register ($55), then an IRQ frame (P = $24, PC = $2864), then a JSR return address
        val s = stack(0xf0, 0x55, 0x24, 0x64, 0x28, 0x6e, 0x28)
        assertEquals(listOf(Caller(Kind.INTERRUPT, 0x2864), Caller(Kind.JSR, 0x286c)), guess(0xf0, s))
    }

    fun testBrkIsNotAnInterruptFrameAndNonJsrIsNoCaller() {
        // B flag set ($34): BRK, not taken; $2c00 + 2 is code but not a JSR
        val s = stack(0xf0, 0x34, 0x64, 0x28, 0x02, 0x2c)
        assertEquals(emptyList<Caller>(), guess(0xf0, s))
    }

    fun testEmptyStack() {
        assertEquals(emptyList<Caller>(), guess(0xff, ByteArray(0x100)))
    }

    private fun hover(line: String, at: String): String? {
        val range = DasmHoverAddress.rangeAt(line, line.indexOf(at)) ?: return null
        return line.substring(range.first, range.last + 1)
    }

    fun testHoverAddress() {
        assertEquals("${'$'}ff07", hover("        lda ${'$'}ff07", "ff07"))
        assertEquals("${'$'}ff07", hover("        lda ${'$'}ff07", "${'$'}ff07"))
        assertEquals("${'$'}fb", hover("loop    sta (${'$'}fb),y ; comment", "fb"))
        assertEquals("%1010", hover("        lda.w %1010,x", "%"))
        assertEquals("251", hover("        lda 251", "251"))
        assertEquals("${'$'}d000", hover("        sta ${'$'}d000+1", "d000"))
    }

    fun testHoverNotAnAddress() {
        assertNull(hover("        lda #${'$'}07", "07"))          // immediate
        assertNull(hover("        lda #<${'$'}1234", "1234"))
        assertNull(hover("        dc.b ${'$'}20,${'$'}30", "30"))     // data
        assertNull(hover("        org ${'$'}1000", "1000"))       // directive
        assertNull(hover("        mymacro ${'$'}1000", "1000"))   // macro call
        assertNull(hover("        lda ${'$'}10 ; ${'$'}ff07", "ff07")) // comment
        assertNull(hover("        lda ${'$'}10,x", "x"))          // not a number
    }
}
