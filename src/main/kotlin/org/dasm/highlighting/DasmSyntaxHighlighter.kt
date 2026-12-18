package org.dasm.highlighting

import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.HighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.TextAttributesKey.createTextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.dasm.psi.DasmTypes
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as Default

class DasmSyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer = DasmHighlightingLexer()

    override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> =
        ATTRIBUTES[tokenType]?.let { arrayOf(it) } ?: TextAttributesKey.EMPTY_ARRAY

    companion object {
        val LABEL = createTextAttributesKey("DASM_LABEL", Default.LABEL)
        val IDENTIFIER = createTextAttributesKey("DASM_IDENTIFIER", Default.IDENTIFIER)
        /** Local label definitions look like global ones by default, references like other identifiers. */
        val LOCAL_LABEL = createTextAttributesKey("DASM_LOCAL_LABEL", LABEL)
        val LOCAL_LABEL_REFERENCE = createTextAttributesKey("DASM_LOCAL_LABEL_REFERENCE", IDENTIFIER)
        val MNEMONIC = createTextAttributesKey("DASM_MNEMONIC", Default.KEYWORD)
        val DIRECTIVE = createTextAttributesKey("DASM_DIRECTIVE", Default.METADATA)
        val NUMBER = createTextAttributesKey("DASM_NUMBER", Default.NUMBER)
        val STRING = createTextAttributesKey("DASM_STRING", Default.STRING)
        val COMMENT = createTextAttributesKey("DASM_COMMENT", Default.LINE_COMMENT)
        val MACRO_ARG = createTextAttributesKey("DASM_MACRO_ARG", Default.PARAMETER)
        val OPERATOR = createTextAttributesKey("DASM_OPERATOR", Default.OPERATION_SIGN)
        val COMMA = createTextAttributesKey("DASM_COMMA", Default.COMMA)
        val PARENTHESES = createTextAttributesKey("DASM_PARENTHESES", Default.PARENTHESES)
        val BRACKETS = createTextAttributesKey("DASM_BRACKETS", Default.BRACKETS)
        val BAD_CHARACTER = createTextAttributesKey("DASM_BAD_CHARACTER", HighlighterColors.BAD_CHARACTER)

        private val ATTRIBUTES: Map<IElementType, TextAttributesKey> = mapOf(
            DasmTypes.LABEL to LABEL,
            DasmHighlightingLexer.LOCAL_LABEL_DEFINITION to LOCAL_LABEL,
            DasmHighlightingLexer.LOCAL_LABEL_REFERENCE to LOCAL_LABEL_REFERENCE,
            DasmTypes.MNEMONIC to MNEMONIC,
            DasmTypes.DIRECTIVE to DIRECTIVE,
            DasmTypes.IDENTIFIER to IDENTIFIER,
            DasmTypes.NUMBER to NUMBER,
            DasmTypes.CHAR to NUMBER,
            DasmTypes.STRING to STRING,
            DasmTypes.COMMENT to COMMENT,
            DasmTypes.MACRO_ARG to MACRO_ARG,
            DasmTypes.OPERATOR to OPERATOR,
            DasmTypes.EQ to OPERATOR,
            DasmTypes.HASH to OPERATOR,
            DasmTypes.COLON to OPERATOR,
            DasmTypes.COMMA to COMMA,
            DasmTypes.LPAREN to PARENTHESES,
            DasmTypes.RPAREN to PARENTHESES,
            DasmTypes.LBRACKET to BRACKETS,
            DasmTypes.RBRACKET to BRACKETS,
            TokenType.BAD_CHARACTER to BAD_CHARACTER,
        )
    }
}
