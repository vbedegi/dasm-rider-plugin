package org.dasm.parser

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.ParsingTestCase
import java.io.File

/** PSI dump tests: each src/test/testData/parser/X.asm is compared with X.txt. */
class DasmParsingTest : ParsingTestCase("parser", "asm", DasmParserDefinition()) {
    override fun getTestDataPath(): String = "src/test/testData"

    override fun skipSpaces(): Boolean = true

    override fun includeRanges(): Boolean = false

    /** The default implementation trims the text, which would move an indented first line to column 0. */
    override fun loadFile(name: String): String =
        StringUtil.convertLineSeparators(File(testDataPath, "parser/$name").readText())

    private fun doErrorTest() {
        doTest(true)
        assertNotNull("expected a parse error", PsiTreeUtil.findChildOfType(myFile, PsiErrorElement::class.java))
    }

    private fun doCleanTest() {
        doTest(true)
        ensureNoErrorElements()
    }

    fun testLabels() = doCleanTest()
    fun testConstants() = doCleanTest()
    fun testInstructions() = doCleanTest()
    fun testDirectives() = doCleanTest()
    fun testMacro() = doCleanTest()
    fun testConditionals() = doCleanTest()
    fun testRepeat() = doCleanTest()
    fun testComments() = doCleanTest()

    // error recovery: an error element, and the following lines still parse (checked in the .txt dumps)
    fun testUnclosedMacro() = doErrorTest()
    fun testUnclosedIf() = doErrorTest()
    fun testStrayEnd() = doErrorTest()
    fun testJunkInLine() = doErrorTest()
}
