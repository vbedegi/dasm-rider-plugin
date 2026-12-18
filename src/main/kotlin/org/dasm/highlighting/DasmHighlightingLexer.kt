package org.dasm.highlighting

import com.intellij.lexer.DelegateLexer
import com.intellij.psi.tree.IElementType
import org.dasm.lexer.DasmLexerAdapter
import org.dasm.psi.DasmTokenType
import org.dasm.psi.DasmTypes

/**
 * Highlighting-only lexer: splits local labels (`.name`, `name$`) into definitions (column 0) and references
 * (anywhere else), so they can be coloured like global labels (Label / Identifier). The parser keeps using
 * [DasmLexerAdapter] and the plain token types.
 */
class DasmHighlightingLexer : DelegateLexer(DasmLexerAdapter()) {
    override fun getTokenType(): IElementType? {
        val type = super.getTokenType()
        if (type != DasmTypes.LOCAL_LABEL && type != DasmTypes.DOLLAR_LABEL) return type
        val start = tokenStart
        val atLineStart = start == 0 || bufferSequence[start - 1].let { it == '\n' || it == '\r' }
        return if (atLineStart) LOCAL_LABEL_DEFINITION else LOCAL_LABEL_REFERENCE
    }

    companion object {
        val LOCAL_LABEL_DEFINITION = DasmTokenType("LOCAL_LABEL_DEFINITION")
        val LOCAL_LABEL_REFERENCE = DasmTokenType("LOCAL_LABEL_REFERENCE")
    }
}
