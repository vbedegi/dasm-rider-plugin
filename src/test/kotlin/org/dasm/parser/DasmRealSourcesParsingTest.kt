package org.dasm.parser

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.ParsingTestCase
import java.io.File

/** Parses every dasm source under src/test/testData/real/; none may contain a parse error. */
class DasmRealSourcesParsingTest : ParsingTestCase("real", "asm", DasmParserDefinition()) {
    override fun getTestDataPath(): String = "src/test/testData"

    fun testNoParseErrors() {
        val files = File(REAL_DIR).walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in setOf("asm", "inc") }
            .sorted()
            .toList()
        assertTrue("no real dasm sources found in $REAL_DIR", files.isNotEmpty())

        val problems = mutableListOf<String>()
        for (file in files) {
            val text = file.readText()
            val psi = createPsiFile(file.nameWithoutExtension, text)
            for (error in PsiTreeUtil.findChildrenOfType(psi, PsiErrorElement::class.java)) {
                val line = text.substring(0, error.textOffset).count { it == '\n' } + 1
                problems += "${file.path}:$line: ${error.errorDescription}"
            }
        }
        assertEmpty("parse errors:\n" + problems.joinToString("\n"), problems)
    }

    companion object {
        const val REAL_DIR = "src/test/testData/real"
    }
}
