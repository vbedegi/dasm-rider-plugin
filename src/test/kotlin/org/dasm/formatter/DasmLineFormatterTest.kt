package org.dasm.formatter

import com.intellij.openapi.util.TextRange
import junit.framework.TestCase

/** Rules of [DasmLineFormatter] with the default options (tabs, column 16, +2 per nesting level). */
class DasmLineFormatterTest : TestCase() {
    private val defaults = DasmFormatOptions()

    private fun check(before: String, after: String, options: DasmFormatOptions = defaults) {
        val formatted = DasmLineFormatter.format(before, options)
        assertEquals(after, formatted)
        assertEquals("not idempotent", formatted, DasmLineFormatter.format(formatted, options))
    }

    fun testLabelAndInstruction() = check("start lda #0", "start\t\tlda #0")

    fun testLabelWithColonAndInstruction() = check(".l01:   cpy \$ff1e", ".l01:\t\tcpy \$ff1e")

    fun testLabelAlone() {
        check("start:   ", "start:")
        check("start", "start")
    }

    fun testLongLabelMovesInstructionToNextLine() {
        check("wait_for_frame_switch: lda frame ; c", "wait_for_frame_switch:\n\t\tlda frame ; c")
        check("a_very_long_macro_label add16 ptr, 1", "a_very_long_macro_label\n\t\tadd16 ptr, 1")
        check("label_of_16_char nop", "label_of_16_char\n\t\tnop") // reaches column 16 exactly
        check("label_of_15_chr nop", "label_of_15_chr\tnop") // still fits
    }

    fun testLongLabelKeepsDirectivesOnItsLine() {
        check("A_LONG_CONSTANT_NAME equ 5", "A_LONG_CONSTANT_NAME equ 5")
        check("A_LONG_CONSTANT_NAME set 5", "A_LONG_CONSTANT_NAME set 5")
        check("A_LONG_CONSTANT_NAME = 5", "A_LONG_CONSTANT_NAME = 5")
        check("render_frame_long: subroutine", "render_frame_long: subroutine")
        check("a_long_table_label dc.b 1,2", "a_long_table_label dc.b 1,2")
    }

    fun testLongLabelSplitCanBeTurnedOff() =
        check("wait_for_frame_switch lda frame", "wait_for_frame_switch lda frame", DasmFormatOptions(splitLongLabels = false))

    /** Inside a block the column is 18: a 16-char label still fits, an 18-char one is split. */
    fun testLongLabelInsideRepeatUsesNestedColumn() = check(
        "  repeat 2\nsixteen_chars_xx nop\neighteen_chars_xxx nop\n  repend",
        "\t\trepeat 2\nsixteen_chars_xx  nop\neighteen_chars_xxx\n\t\t  nop\n\t\trepend",
    )

    fun testIndentedInstruction() {
        check("  lda #0", "\t\tlda #0")
        check("\tsta \$ff3f", "\t\tsta \$ff3f")
        check("        jsr   init", "\t\tjsr init")
    }

    fun testInstructionWithCommentKeepsGap() =
        check("    lda #0     ; load", "\t\tlda #0     ; load")

    fun testLabelWithCommentKeepsGap() = check("start   ; entry", "start   ; entry")

    fun testCommentOnlyLinesUnchanged() {
        check("; full line", "; full line")
        check("        ; indented comment   ", "        ; indented comment")
    }

    fun testDirective() {
        check("  org \$2000, \$ea", "\t\torg \$2000, \$ea")
        check("  processor 6502", "\t\tprocessor 6502")
    }

    fun testByteListKeepsOperandSpacing() = check("  .byte 1, 2,3", "\t\t.byte 1, 2,3")

    fun testConstants() {
        check("d0 = \$d0", "d0 = \$d0")
        check("d2=d0+2", "d2=d0+2")
        check("SPRITE_WIDTH   = 160   ", "SPRITE_WIDTH   = 160") // aligned `=` kept
        check("ROW_COUNT    =    26 ; rows", "ROW_COUNT    =    26 ; rows")
        check("xx      set 0", "xx\t\tset 0")
        check("count equ 40", "count\t\tequ 40")
    }

    fun testEmptyLinesKept() = check("start\n\n   \n\tnop\n", "start\n\n\n\t\tnop\n")

    fun testMacroBodyIsNested() = check(
        "        mac add16c\n        clc\n        if {2} > 255\n          lda {1}+1\n        else\n" +
            "          bcc .01\n.01\n        endif\n        endm\n        add16c ptr, 1",
        "\t\tmac add16c\n\t\t  clc\n\t\t  if {2} > 255\n\t\t    lda {1}+1\n\t\t  else\n" +
            "\t\t    bcc .01\n.01\n\t\t  endif\n\t\tendm\n\t\tadd16c ptr, 1",
    )

    fun testRepeatBodyWithLabels() = check(
        "next_scanline:\nxx\t\tset 0\n\t\trepeat 4\n\t\tdc.b xx\nxx\t\tset xx+1\n\t\trepend\n",
        "next_scanline:\nxx\t\tset 0\n\t\trepeat 4\n\t\t  dc.b xx\nxx\t\t  set xx+1\n\t\trepend\n",
    )

    fun testBlockCommentLinesUnchanged() =
        check("  /* a\n     b */\n  nop", "  /* a\n     b */\n\t\tnop")

    fun testHexDirective() = check("  hex 1A2b 3c", "\t\thex 1A2b 3c")

    fun testSpacesAndOtherColumn() {
        val options = DasmFormatOptions(mnemonicColumn = 8, useTabs = false)
        check("start lda #0\n\tnop\n  if 1\n  rts\n  endif", "start   lda #0\n        nop\n        if 1\n          rts\n        endif", options)
    }

    fun testTabsReachNonTabStopColumn() =
        check("x lda", "x\t   lda", DasmFormatOptions(mnemonicColumn = 11))

    fun testCaseOptions() {
        val options = DasmFormatOptions(mnemonicCase = CaseStyle.UPPER, hexCase = CaseStyle.LOWER)
        check("  Lda #\$FF\n  hex 1A2B\n  dc.b 0X1F, %1010", "\t\tLDA #\$ff\n\t\thex 1a2b\n\t\tdc.b 0X1f, %1010", options)
    }

    fun testOnlySelectedLinesChange() {
        val text = "a lda #1\nb lda #2\nc lda #3"
        val second = TextRange(text.indexOf("b lda"), text.indexOf("b lda") + 3)
        assertEquals("a lda #1\nb\t\tlda #2\nc lda #3", DasmLineFormatter.format(text, defaults, listOf(second)))
    }

    fun testStringsAndCharsUntouched() =
        check("  dc.b \"a  b\", ' , 'x  ; c", "\t\tdc.b \"a  b\", ' , 'x  ; c")
}
