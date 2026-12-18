package org.dasm.debug

import junit.framework.TestCase
import org.dasm.debug.DasmStepping.Kind
import org.dasm.run.DasmListing.SourceLine
import java.io.File

class DasmSteppingTest : TestCase() {
    private val main = File("main.asm")
    private val inc = File("macros.inc")
    private fun m(line: Int) = SourceLine(main, line)
    private fun i(line: Int) = SourceLine(inc, line)

    // main.asm:10 calls a macro whose body is macros.inc:2..4 at $1000..$1004; main.asm:11 is at $1006.
    private val addresses = mapOf(m(10) to listOf(0x1000), i(2) to listOf(0x1000), i(3) to listOf(0x1002), m(11) to listOf(0x1006))
    private fun addressesOf(line: SourceLine) = addresses[line].orEmpty()

    fun testFirstInstructionOfExpansionIsShownAtTheCallLine() {
        assertEquals(listOf(m(10)), DasmStepping.shownFrames(listOf(m(10), i(2)), 0x1000, null, ::addressesOf))
        assertEquals(listOf(m(10), i(3)), DasmStepping.shownFrames(listOf(m(10), i(3)), 0x1002, null, ::addressesOf))
        assertEquals(listOf(m(11)), DasmStepping.shownFrames(listOf(m(11)), 0x1006, null, ::addressesOf))
        assertEquals(emptyList<SourceLine>(), DasmStepping.shownFrames(emptyList(), 0xfce3, null, ::addressesOf))
    }

    fun testBreakpointInMacroBodyShowsTheBodyLine() {
        assertEquals(listOf(m(10), i(2)), DasmStepping.shownFrames(listOf(m(10), i(2)), 0x1000, i(2), ::addressesOf))
        // a breakpoint on the call line shows the call line
        assertEquals(listOf(m(10)), DasmStepping.shownFrames(listOf(m(10), i(2)), 0x1000, m(10), ::addressesOf))
    }

    fun testStepOverRunsAWholeMacroCall() {
        val start = listOf(m(10))
        assertTrue(DasmStepping.continues(Kind.OVER, start, listOf(m(10), i(3))))
        assertFalse(DasmStepping.continues(Kind.OVER, start, listOf(m(11))))
    }

    fun testStepOverInsideAMacroBodyGoesLineByLine() {
        val start = listOf(m(10), i(2))
        assertFalse(DasmStepping.continues(Kind.OVER, start, listOf(m(10), i(3))))
        assertFalse(DasmStepping.continues(Kind.OVER, start, listOf(m(11))))
        // a nested macro called from the body line is part of that line
        assertTrue(DasmStepping.continues(Kind.OVER, start, listOf(m(10), i(2), i(20))))
    }

    fun testStepOverOnALineWithSeveralInstructions() {
        // a REPEAT line: several addresses, same line
        assertTrue(DasmStepping.continues(Kind.OVER, listOf(m(5)), listOf(m(5))))
    }

    fun testUnknownCodeEndsAStep() {
        assertFalse(DasmStepping.continues(Kind.OVER, listOf(m(10)), emptyList()))
        assertFalse(DasmStepping.continues(Kind.OVER, emptyList(), listOf(m(10))))
    }

    fun testStepOutOfMacro() {
        val start = listOf(m(10), i(2))
        assertTrue(DasmStepping.continues(Kind.OUT_OF_MACRO, start, listOf(m(10), i(3))))
        assertFalse(DasmStepping.continues(Kind.OUT_OF_MACRO, start, listOf(m(11))))
        assertFalse(DasmStepping.continues(Kind.OUT_OF_MACRO, start, listOf(m(12), i(2))))   // another call of the same macro
    }

    fun testStepIntoIsOneInstruction() {
        assertFalse(DasmStepping.continues(Kind.INTO, listOf(m(10)), listOf(m(10), i(3))))
    }
}
