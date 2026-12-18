package org.dasm.highlighting

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import org.dasm.DasmIcons
import javax.swing.Icon
import org.dasm.highlighting.DasmSyntaxHighlighter as H

class DasmColorSettingsPage : ColorSettingsPage {
    override fun getIcon(): Icon = DasmIcons.FILE

    override fun getHighlighter(): SyntaxHighlighter = H()

    override fun getDemoText(): String = DEMO_TEXT

    override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey>? = null

    override fun getAttributeDescriptors(): Array<AttributesDescriptor> = DESCRIPTORS

    override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY

    override fun getDisplayName(): String = "dasm"

    companion object {
        private val DESCRIPTORS = arrayOf(
            AttributesDescriptor("Label", H.LABEL),
            AttributesDescriptor("Local label definition (.name, name$)", H.LOCAL_LABEL),
            AttributesDescriptor("Local label reference", H.LOCAL_LABEL_REFERENCE),
            AttributesDescriptor("Mnemonic", H.MNEMONIC),
            AttributesDescriptor("Directive", H.DIRECTIVE),
            AttributesDescriptor("Identifier", H.IDENTIFIER),
            AttributesDescriptor("Number", H.NUMBER),
            AttributesDescriptor("String", H.STRING),
            AttributesDescriptor("Comment", H.COMMENT),
            AttributesDescriptor("Macro argument", H.MACRO_ARG),
            AttributesDescriptor("Operator", H.OPERATOR),
            AttributesDescriptor("Comma", H.COMMA),
            AttributesDescriptor("Parentheses", H.PARENTHESES),
            AttributesDescriptor("Brackets", H.BRACKETS),
            AttributesDescriptor("Bad character", H.BAD_CHARACTER),
        )

        /** Shows every token category; also checked by DasmColorSettingsPageTest. */
        val DEMO_TEXT: String = """
            |        processor 6502
            |; constants
            |SCREEN  = ${'$'}0c00
            |count   equ 40
            |xx      set %0101
            |
            |        mac add16c          ; {1} += {2}
            |        clc
            |        lda {1}
            |        adc #<{2}
            |        sta {1}
            |        endm
            |
            |        org ${'$'}1001
            |start:  ldx #count-1
            |        subroutine
            |.loop   lda message,x
            |        sta SCREEN+[xx*2],x
            |        dex
            |        bpl .loop
            |1${'$'}      add16c ptr, ${'$'}28
            |        bne 1${'$'}
            |        jmp (vector)
            |message dc.b "HELLO", 'A, 017, 0
            |        hex 1A2B 3C
            |        /* block
            |           comment */
            |        include "defs.inc"
            |        lda `oops
        """.trimMargin()
    }
}
