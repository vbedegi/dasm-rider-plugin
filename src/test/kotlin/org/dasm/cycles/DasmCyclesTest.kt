package org.dasm.cycles

import junit.framework.TestCase
import org.dasm.debug.DasmAccessors

class DasmCyclesTest : TestCase() {
    /**
     * www.masswerk.at/6502/6502_instruction_set.html, rows $0x..$Fx: cycles, `p` +1 on a page cross, `b` branch,
     * `J` JAM. The table in [DasmCycles] comes from www.oxyron.de; this is the second, independent source.
     */
    private val masswerk = """
        7- 6- J 8- 3- 3- 5- 5- 3- 2- 2- 2- 4- 4- 6- 6-
        2b 5p J 8- 4- 4- 6- 6- 2- 4p 2- 7- 4p 4p 7- 7-
        6- 6- J 8- 3- 3- 5- 5- 4- 2- 2- 2- 4- 4- 6- 6-
        2b 5p J 8- 4- 4- 6- 6- 2- 4p 2- 7- 4p 4p 7- 7-
        6- 6- J 8- 3- 3- 5- 5- 3- 2- 2- 2- 3- 4- 6- 6-
        2b 5p J 8- 4- 4- 6- 6- 2- 4p 2- 7- 4p 4p 7- 7-
        6- 6- J 8- 3- 3- 5- 5- 4- 2- 2- 2- 5- 4- 6- 6-
        2b 5p J 8- 4- 4- 6- 6- 2- 4p 2- 7- 4p 4p 7- 7-
        2- 6- 2- 6- 3- 3- 3- 3- 2- 2- 2- 2- 4- 4- 4- 4-
        2b 6- J 6- 4- 4- 4- 4- 2- 5- 2- 5- 5- 5- 5- 5-
        2- 6- 2- 6- 3- 3- 3- 3- 2- 2- 2- 2- 4- 4- 4- 4-
        2b 5p J 5p 4- 4- 4- 4- 2- 4p 2- 4p 4p 4p 4p 4p
        2- 6- 2- 8- 3- 3- 5- 5- 2- 2- 2- 2- 4- 4- 6- 6-
        2b 5p J 8- 4- 4- 6- 6- 2- 4p 2- 7- 4p 4p 7- 7-
        2- 6- 2- 8- 3- 3- 5- 5- 2- 2- 2- 2- 4- 4- 6- 6-
        2b 5p J 8- 4- 4- 6- 6- 2- 4p 2- 7- 4p 4p 7- 7-
    """.trim().split(Regex("\\s+"))

    fun testTableAgreesWithTheSecondSource() {
        assertEquals(256, masswerk.size)
        for (opcode in 0..255) {
            val op = DasmCycles.opcode(opcode)
            val actual = if (op == null) "J" else "${op.base}" + when {
                op.branch -> "b"
                op.pageCross -> "p"
                else -> "-"
            }
            assertEquals("opcode $%02x".format(opcode), masswerk[opcode], actual)
        }
    }

    /** Lengths from the addressing modes agree with the watchpoints' opcode lengths (written independently). */
    fun testLengthsAgreeWithTheAccessors() {
        for (opcode in 0..255) {
            val op = DasmCycles.opcode(opcode) ?: continue
            assertEquals("opcode $%02x".format(opcode), DasmAccessors.opcodeLength(opcode), DasmCycles.length(op))
        }
    }

    fun testFixedAndPageCrossing() {
        assertEquals(DasmCycles.Cycles(2, 2), DasmCycles.of(0x1000, listOf(0xa9, 0x01)))             // lda #1
        assertEquals(DasmCycles.Cycles(4, 5, pageCross = true), DasmCycles.of(0x1000, listOf(0xbd, 0x34, 0x12))) // lda $1234,x
        assertEquals(DasmCycles.Cycles(4, 4), DasmCycles.of(0x1000, listOf(0xbd, 0x00, 0x12)))       // lda $1200,x: never crosses
        assertEquals(DasmCycles.Cycles(4, 4), DasmCycles.of(0x1000, listOf(0xb9, 0x00, 0x12)))       // lda $1200,y
        assertEquals(DasmCycles.Cycles(5, 6, pageCross = true), DasmCycles.of(0x1000, listOf(0xb1, 0xd0)))       // lda ($d0),y
        assertEquals(DasmCycles.Cycles(5, 5), DasmCycles.of(0x1000, listOf(0x9d, 0x34, 0x12)))       // sta abs,x: always 5
        assertEquals(DasmCycles.Cycles(7, 7), DasmCycles.of(0x1000, listOf(0xfe, 0x34, 0x12)))       // inc abs,x
        assertNull(DasmCycles.of(0x1000, listOf(0x02)))                                             // JAM
        assertNull(DasmCycles.of(0x1000, listOf(0xbd, 0x34)))                                       // not a whole instruction
    }

    fun testBranchTargetPage() {
        fun taken(address: Int, offset: Int) = DasmCycles.of(address, listOf(0xd0, offset and 0xff))!!.max
        assertEquals(3, taken(0x1010, -4))     // next $1012 → $100e, same page
        assertEquals(4, taken(0x1000, -4))     // next $1002 → $0ffe, other page
        assertEquals(3, taken(0x10fe, 0x10))   // next $1100 → $1110, same page as the next instruction
        assertEquals(4, taken(0x10fc, 0x10))   // next $10fe → $110e
        assertEquals(2, DasmCycles.of(0x1000, listOf(0xd0, 0x00))!!.min)
    }

    fun testText() {
        assertEquals("4", DasmCycles.Cycles(4, 4).text)
        assertEquals("4-5", DasmCycles.Cycles(4, 5, pageCross = true).text)
        assertEquals("2/3", DasmCycles.Cycles(2, 3, branch = true, takenMin = 3).text)
        assertEquals("2/3-4", DasmCycles.Cycles(2, 3, branch = true, takenMin = 3).merge(DasmCycles.Cycles(2, 4, branch = true, takenMin = 4)).text)
    }
}
