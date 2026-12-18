package org.dasm.debug

import junit.framework.TestCase
import org.dasm.debug.DasmInlineOperands.Kind
import org.dasm.debug.DasmInlineOperands.Operand

class DasmInlineOperandsTest : TestCase() {
    private fun of(line: String) = DasmInlineOperands.of(line)

    fun testDirect() {
        assertEquals(Operand("counter", Kind.BYTE), of("        lda counter"))
        assertEquals(Operand("ticks", Kind.BYTE), of("\t\tinc ticks   ; next frame"))
        assertEquals(Operand("save_a", Kind.BYTE), of("        STA save_a"))
        assertEquals(Operand(".tmp", Kind.BYTE), of("        sta .tmp"))
        assertEquals(Operand("1$", Kind.BYTE), of("        dec 1$"))
    }

    fun testLabelInFront() {
        assertEquals(Operand("ptr", Kind.WORD), of(".loop   lda (ptr),y"))
        assertEquals(Operand("counter", Kind.BYTE), of("start:  ldx counter"))
        assertNull(of("main_loop:"))
        assertNull(of(".done   rts"))
    }

    fun testPointers() {
        assertEquals(Operand("ptr", Kind.WORD), of("        sta ( ptr ) , y"))
        assertEquals(Operand("table", Kind.WORD), of("        lda (table,x)"))
        assertEquals(Operand("vector", Kind.WORD), of("        jmp (vector)"))
    }

    fun testNothingToShow() {
        assertNull(of("        lda #COLOR"))
        assertNull(of("        lda table,x"))
        assertNull(of("        lda ptr+1"))
        assertNull(of("        asl a"))
        assertNull(of("        asl"))
        assertNull(of("        bne .loop"))
        assertNull(of("        jmp main_loop"))
        assertNull(of("        jsr print_string"))
        assertNull(of("        pushregs"))
        assertNull(of("        dc.b 1, 2"))
        assertNull(of("; lda counter"))
        assertNull(of(""))
    }

    fun testText() {
        val memory = ByteArray(0x10000)
        memory[0xd0] = 0x03; memory[0xd1] = 0x12; memory[0xffff] = 0x41
        assertEquals("$03 (3)", DasmInlineOperands.text(Kind.BYTE, memory, 0xd0))
        assertEquals("$1203", DasmInlineOperands.text(Kind.WORD, memory, 0xd0))
        assertEquals("$0041", DasmInlineOperands.text(Kind.WORD, memory, 0xffff))
    }
}
