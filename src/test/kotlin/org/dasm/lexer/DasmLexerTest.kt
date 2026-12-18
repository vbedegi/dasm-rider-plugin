package org.dasm.lexer

import com.intellij.lexer.Lexer
import com.intellij.psi.TokenType
import com.intellij.testFramework.LexerTestCase

class DasmLexerTest : LexerTestCase() {
    override fun createLexer(): Lexer = DasmLexerAdapter()

    override fun getDirPath(): String = "src/test/testData/lexer"

    /** Tokens as "TYPE:text", whitespace dropped, EOL shown as "EOL". */
    private fun tokens(text: String): List<String> {
        val lexer = createLexer()
        lexer.start(text)
        val out = mutableListOf<String>()
        while (lexer.tokenType != null) {
            val type = lexer.tokenType!!
            when {
                type == TokenType.WHITE_SPACE -> {}
                type.toString() == "EOL" -> out += "EOL"
                else -> out += "$type:${lexer.tokenText}"
            }
            lexer.advance()
        }
        return out
    }

    private fun assertTokens(text: String, vararg expected: String) {
        assertEquals(text, expected.toList(), tokens(text))
        checkCorrectRestart(text)
    }

    // --- column 0 vs indented

    fun testLabelAtColumnZero() =
        assertTokens("start lda #1", "LABEL:start", "MNEMONIC:lda", "HASH:#", "NUMBER:1")

    fun testLabelWithColon() =
        assertTokens("start:\tlda #1", "LABEL:start", "COLON::", "MNEMONIC:lda", "HASH:#", "NUMBER:1")

    fun testLabelAlone() = assertTokens("start:", "LABEL:start", "COLON::")

    fun testIndentedIdentifierIsNotALabel() {
        assertTokens("        start", "IDENTIFIER:start")
        assertTokens("\tlda #1", "MNEMONIC:lda", "HASH:#", "NUMBER:1")
        assertTokens("  org \$1000", "DIRECTIVE:org", "NUMBER:\$1000")
    }

    fun testMacroCallWithArguments() =
        assertTokens(
            "\tadd16c ptr, \$28",
            "IDENTIFIER:add16c", "IDENTIFIER:ptr", "COMMA:,", "NUMBER:\$28",
        )

    // --- local labels

    fun testLocalLabels() {
        assertTokens(".loop dex", "LOCAL_LABEL:.loop", "MNEMONIC:dex")
        assertTokens(".l01:   cpy \$ff1e", "LOCAL_LABEL:.l01", "COLON::", "MNEMONIC:cpy", "NUMBER:\$ff1e")
        assertTokens(".01", "LOCAL_LABEL:.01")
        assertTokens("\tbne .loop", "MNEMONIC:bne", "LOCAL_LABEL:.loop")
    }

    fun testDollarLabels() {
        assertTokens("loop$ dex", "DOLLAR_LABEL:loop$", "MNEMONIC:dex")
        assertTokens("1$", "DOLLAR_LABEL:1$")
        assertTokens("\tbne 1$", "MNEMONIC:bne", "DOLLAR_LABEL:1$")
    }

    // --- mnemonics and directives

    fun testMnemonicCaseInsensitive() {
        assertTokens("\tlda", "MNEMONIC:lda")
        assertTokens("\tLDA", "MNEMONIC:LDA")
        assertTokens("\tLda", "MNEMONIC:Lda")
    }

    fun testMnemonicWithDotAndForceExtension() {
        assertTokens("\t.lda #0", "MNEMONIC:.lda", "HASH:#", "NUMBER:0")
        assertTokens("\tlda.w \$80", "MNEMONIC:lda.w", "NUMBER:\$80")
    }

    fun testDirectives() {
        for (d in listOf("org", ".org", "ORG", "seg.u", "dc.b", ".byte", "DS.W", "processor", "subroutine", "endm")) {
            assertTokens("\t$d", "DIRECTIVE:$d")
        }
    }

    fun testAssignmentForms() {
        assertTokens("d0 = \$d0", "LABEL:d0", "EQ:=", "NUMBER:\$d0")
        assertTokens("d2=d0+2", "LABEL:d2", "EQ:=", "IDENTIFIER:d0", "OPERATOR:+", "NUMBER:2")
        assertTokens("count equ 40", "LABEL:count", "DIRECTIVE:equ", "NUMBER:40")
        assertTokens(
            "xx\t\tset xx+1",
            "LABEL:xx", "DIRECTIVE:set", "IDENTIFIER:xx", "OPERATOR:+", "NUMBER:1",
        )
    }

    // --- literals

    fun testNumbersAndChars() =
        assertTokens(
            "\tdc.b \$FF, %1010, 017, 42, 0x1f, 'A, ' ",
            "DIRECTIVE:dc.b",
            "NUMBER:\$FF", "COMMA:,", "NUMBER:%1010", "COMMA:,", "NUMBER:017", "COMMA:,",
            "NUMBER:42", "COMMA:,", "NUMBER:0x1f", "COMMA:,", "CHAR:'A", "COMMA:,", "CHAR:' ",
        )

    fun testStrings() {
        assertTokens("\tinclude \"..\\macros.inc\"", "DIRECTIVE:include", "STRING:\"..\\macros.inc\"")
        assertTokens(
            "\tECHO \"charsets: \", charsets",
            "DIRECTIVE:ECHO", "STRING:\"charsets: \"", "COMMA:,", "IDENTIFIER:charsets",
        )
    }

    fun testHexDirectiveData() =
        assertTokens("\thex 1A45 45 13254f", "DIRECTIVE:hex", "NUMBER:1A45", "NUMBER:45", "NUMBER:13254f")

    fun testMacroArgument() =
        assertTokens(
            "\tadc #<{2}\n\tsta {1}+1",
            "MNEMONIC:adc", "HASH:#", "OPERATOR:<", "MACRO_ARG:{2}", "EOL",
            "MNEMONIC:sta", "MACRO_ARG:{1}", "OPERATOR:+", "NUMBER:1",
        )

    // --- comments

    fun testComments() {
        assertTokens("; full line", "COMMENT:; full line")
        assertTokens("\t\t; indented", "COMMENT:; indented")
        assertTokens("\tlda #0 ; after", "MNEMONIC:lda", "HASH:#", "NUMBER:0", "COMMENT:; after")
        assertTokens("start ; label", "LABEL:start", "COMMENT:; label")
    }

    fun testBlockComment() {
        assertTokens("\t/* a\n  b */\n\tnop", "COMMENT:/* a\n  b */", "EOL", "MNEMONIC:nop")
        assertTokens("\tlda #0 /* x */", "MNEMONIC:lda", "HASH:#", "NUMBER:0", "COMMENT:/* x */")
        assertTokens("/* unterminated\nnop", "COMMENT:/* unterminated\nnop")
    }

    // --- expressions

    fun testBracketExpression() =
        assertTokens(
            "\tlda #[x+1]*2",
            "MNEMONIC:lda", "HASH:#", "LBRACKET:[", "IDENTIFIER:x", "OPERATOR:+", "NUMBER:1",
            "RBRACKET:]", "OPERATOR:*", "NUMBER:2",
        )

    fun testIndirectAndIndexed() {
        assertTokens(
            "\tlda (ptr),y",
            "MNEMONIC:lda", "LPAREN:(", "IDENTIFIER:ptr", "RPAREN:)", "COMMA:,", "IDENTIFIER:y",
        )
        assertTokens("\tbne *-3", "MNEMONIC:bne", "OPERATOR:*", "OPERATOR:-", "NUMBER:3")
        assertTokens("\tif {2} > 255", "DIRECTIVE:if", "MACRO_ARG:{2}", "OPERATOR:>", "NUMBER:255")
    }

    fun testCurrentLocationAndDottedSymbols() {
        assertTokens(". = .+3", "IDENTIFIER:.", "EQ:=", "IDENTIFIER:.", "OPERATOR:+", "NUMBER:3")
        assertTokens("\tjmp foo.bar", "MNEMONIC:jmp", "IDENTIFIER:foo.bar")
    }

    fun testMultipleLines() =
        assertTokens(
            "start\n\tlda #1\n\n.l rts\n",
            "LABEL:start", "EOL", "MNEMONIC:lda", "HASH:#", "NUMBER:1", "EOL", "EOL",
            "LOCAL_LABEL:.l", "MNEMONIC:rts", "EOL",
        )

    fun testBadCharacter() = assertTokens("\tlda `x", "MNEMONIC:lda", "BAD_CHARACTER:`", "IDENTIFIER:x")
}
