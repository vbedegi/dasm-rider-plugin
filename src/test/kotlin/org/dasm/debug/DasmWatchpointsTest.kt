package org.dasm.debug

import junit.framework.TestCase

/** [DasmAccessors] on the probe program of 2026-12-05 (see [DasmRunControl]). */
class DasmWatchpointsTest : TestCase() {
    // $100d jsr sub / $1010 inc $0c00 / $1013 jmp loop / $1016 lda #8 / $1018 sta $d0 / $101a ldy #0 / … / $1024 dec $d0 / $1026 bne
    private val program = mapOf(
        0x100d to byteArrayOf(0x20, 0x16, 0x10), 0x1010 to byteArrayOf(0xee.toByte(), 0x00, 0x0c), 0x1013 to byteArrayOf(0x4c, 0x0d, 0x10),
        0x1016 to byteArrayOf(0xa9.toByte(), 0x08), 0x1018 to byteArrayOf(0x85.toByte(), 0xd0.toByte()), 0x101a to byteArrayOf(0xa0.toByte(), 0x00),
        0x1024 to byteArrayOf(0xc6.toByte(), 0xd0.toByte()), 0x1026 to byteArrayOf(0xd0.toByte(), 0xf2.toByte()),
    )
    private val memory = ByteArray(0x10000).also { m -> program.forEach { (a, bytes) -> bytes.copyInto(m, a) } }

    private fun accessor(pc: Int) = DasmAccessors.accessor(pc, memory.copyOfRange(pc - 3, pc)) { it in program }

    fun testStoreStopsAfterTheInstruction() {
        assertEquals(0x1018, accessor(0x101a))   // sta $d0
        assertEquals(0x1024, accessor(0x1026))   // dec $d0
        assertEquals(0x1010, accessor(0x1013))   // inc $0c00 (3 bytes)
    }

    /** JSR stack pushes stop at the JSR target; the `jmp loop` ending right before it in memory is unrelated. */
    fun testStackPushHasNoAccessor() {
        assertNull(accessor(0x1016))
    }

    fun testOnlyInstructionsThatAccessMemoryAndFallThrough() {
        for (op in listOf(0x85, 0x8d, 0x91, 0x9d, 0x99, 0xe6, 0xee, 0xad, 0xb1, 0xbd, 0xb9, 0x48, 0x68, 0x08, 0x28, 0x24, 0x2c, 0x87, 0xaf)) {
            assertTrue("opcode $%02x".format(op), DasmAccessors.accessesAndFallsThrough(op))
        }
        for (op in listOf(0x4c, 0x6c, 0x20, 0x60, 0x40, 0x00, 0xd0, 0x10, 0xa9, 0xa2, 0xa0, 0xc9, 0x09, 0xea, 0xe8, 0xca, 0x0a, 0x18, 0xaa, 0x02, 0x80, 0x0b)) {
            assertFalse("opcode $%02x".format(op), DasmAccessors.accessesAndFallsThrough(op))
        }
    }

    fun testNotInTheListing() {
        assertNull(DasmAccessors.accessor(0xe00a, byteArrayOf(0x00, 0x85.toByte(), 0xd0.toByte())) { false })
    }

    fun testOpcodeLengths() {
        val expected = mapOf(
            0x00 to 1, 0x20 to 3, 0x40 to 1, 0x60 to 1, 0xa0 to 2, 0xa9 to 2, 0xad to 3, 0xbd to 3, 0xb9 to 3,
            0x85 to 2, 0x8d to 3, 0x91 to 2, 0x99 to 3, 0x9d to 3, 0x95 to 2, 0x96 to 2, 0xe6 to 2, 0xee to 3,
            0x0a to 1, 0x48 to 1, 0xea to 1, 0x10 to 2, 0xd0 to 2, 0x4c to 3, 0x6c to 3, 0x02 to 1, 0x82 to 2,
            0x8f to 3, 0x87 to 2, 0x97 to 2, 0x9f to 3, 0x0c to 3, 0x1a to 1, 0x80 to 2,
        )
        for ((opcode, length) in expected) assertEquals("opcode $%02x".format(opcode), length, DasmAccessors.opcodeLength(opcode))
    }
}
