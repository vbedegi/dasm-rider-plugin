package org.dasm.editor

import com.intellij.codeInsight.highlighting.HighlightUsagesHandler
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class DasmBlockKeywordsTest : BasePlatformTestCase() {
    private val source = "        mac foo\n        if 1\n        nop\n        else\n        repeat 2\n        nop\n        repend\n        endif\n        endm\n"

    /** The block keywords found from the keyword [at] (its first occurrence in [source]). */
    private fun keywordsFrom(at: String): List<String> {
        myFixture.configureByText("main.asm", source)
        val token = myFixture.file.findElementAt(source.indexOf(at))!!
        return DasmBlockKeywordsHighlighterFactory.blockKeywords(token).map { it.text }
    }

    fun testMacro() {
        assertEquals(listOf("mac", "endm"), keywordsFrom("mac"))
        assertEquals(listOf("mac", "endm"), keywordsFrom("endm"))
    }

    fun testIfElseEndifNotTheNestedRepeat() {
        assertEquals(listOf("if", "else", "endif"), keywordsFrom("else"))
        assertEquals(listOf("repeat", "repend"), keywordsFrom("repend"))
    }

    fun testNotOnOtherWords() {
        assertEmpty(keywordsFrom("nop"))
        assertEmpty(keywordsFrom("foo"))
    }

    /** Highlight Usages (Ctrl+Shift+F7) on `mac` highlights `mac` and `endm`. */
    fun testHighlightUsages() {
        myFixture.configureByText("main.asm", source.replaceFirst("mac", "m<caret>ac"))
        HighlightUsagesHandler.invoke(project, myFixture.editor, myFixture.file)
        val highlighted = myFixture.editor.markupModel.allHighlighters.map { myFixture.editor.document.getText(it.textRange) }
        assertSameElements(highlighted, "mac", "endm")
    }
}
