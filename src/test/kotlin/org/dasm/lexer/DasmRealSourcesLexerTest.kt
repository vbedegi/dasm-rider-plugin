package org.dasm.lexer

import com.intellij.lexer.Lexer
import com.intellij.psi.TokenType
import com.intellij.testFramework.LexerTestCase
import java.io.File

/** Lexes every dasm source under src/test/testData/real/. */
class DasmRealSourcesLexerTest : LexerTestCase() {
    override fun createLexer(): Lexer = DasmLexerAdapter()

    override fun getDirPath(): String = REAL_DIR

    private fun realFiles(): List<File> {
        val files = File(REAL_DIR).walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in setOf("asm", "inc") }
            .sorted()
            .toList()
        assertTrue("no real dasm sources found in $REAL_DIR", files.isNotEmpty())
        return files
    }

    fun testNoBadCharacters() {
        val problems = mutableListOf<String>()
        for (file in realFiles()) {
            val text = file.readText()
            val lexer = createLexer()
            lexer.start(text)
            while (lexer.tokenType != null) {
                if (lexer.tokenType == TokenType.BAD_CHARACTER) {
                    val line = text.substring(0, lexer.tokenStart).count { it == '\n' } + 1
                    problems += "${file.path}:$line: '${lexer.tokenText}'"
                }
                lexer.advance()
            }
        }
        assertEmpty("BAD_CHARACTER tokens:\n" + problems.joinToString("\n"), problems)
    }

    /** Incremental re-lexing (used by the editor highlighter) must give the same tokens as a full pass. */
    fun testRestartable() {
        for (file in realFiles()) {
            checkCorrectRestart(file.readText())
        }
    }

    companion object {
        const val REAL_DIR = "src/test/testData/real"
    }
}
