package org.dasm.editor

import com.intellij.codeInsight.template.impl.TemplateManagerImpl
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class DasmLiveTemplatesTest : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
    }

    /** Types [abbreviation] + Tab at the caret of [before], then [typed] into the first variable. */
    private fun expand(before: String, abbreviation: String, typed: String, expected: String) {
        myFixture.configureByText("main.asm", before)
        myFixture.type(abbreviation)
        myFixture.type('\t')
        myFixture.type(typed)
        myFixture.checkResult(expected)
    }

    fun testMacro() = expand("\t\t<caret>\n", "mac", "setptr", "\t\tmac setptr\n\t\t\n\t\tendm\n")

    fun testIfElse() = expand("\t\t<caret>\n", "ife", "DEBUG", "\t\tif DEBUG\n\t\t\n\t\telse\n\t\t\n\t\tendif\n")

    fun testRepeat() = expand("\t\t<caret>\n", "rep", "4", "\t\trepeat 4\n\t\t\n\t\trepend\n")

    fun testSubroutineAtColumnZero() = expand("<caret>\n", "sub", "clear", "clear\tsubroutine\n\t\t\n\t\trts\n")

    fun testNotInComment() {
        myFixture.configureByText("main.asm", "\t\t; <caret>\n")
        myFixture.type("mac")
        myFixture.type('\t')
        myFixture.checkResult("\t\t; mac\t\n")
    }
}
