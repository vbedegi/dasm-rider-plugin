package org.dasm.completion

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class DasmCompletionTest : BasePlatformTestCase() {
    private fun complete(text: String): List<String> {
        myFixture.configureByText("main.asm", text)
        myFixture.completeBasic()
        return myFixture.lookupElementStrings.orEmpty()
    }

    fun testGlobalSymbolsInOperand() {
        val items = complete(
            "screen  = \$0c00\nstart   lda #0\n        sta s<caret>\nsetup   rts\n",
        )
        assertContainsElements(items, "screen", "start", "setup")
    }

    fun testSymbolsFromIncludedFiles() {
        myFixture.addFileToProject("defs.inc", "COLOR = \$ff15\nclear   rts\n")
        val items = complete("        include \"defs.inc\"\n        jsr <caret>\n")
        assertContainsElements(items, "COLOR", "clear")
    }

    /** A single match is inserted at once, with the leading "." kept once. */
    fun testLocalLabelsOfTheCurrentSubroutineOnly() {
        myFixture.configureByText(
            "main.asm",
            "one     subroutine\n.loop   dex\n        bne .loop\ntwo     subroutine\n.wait   dey\n        bne .w<caret>\n",
        )
        myFixture.completeBasic()
        myFixture.checkResult("one     subroutine\n.loop   dex\n        bne .loop\ntwo     subroutine\n.wait   dey\n        bne .wait\n")
    }

    fun testLocalLabelsNotFromOtherSubroutines() {
        val items = complete("one     subroutine\n.loop   dex\n.later  rts\ntwo     subroutine\n.wait   dey\n.done   rts\n        bne .<caret>\n")
        assertContainsElements(items, ".wait", ".done")
        assertDoesntContain(items, ".loop", ".later")
    }

    fun testDollarLabelsOfTheCurrentScopeOnly() {
        val items = complete("first\n1$      dex\nsecond\n2$      dey\n        bne <caret>\n")
        assertContainsElements(items, "2$", "first", "second")
        assertDoesntContain(items, "1$")
    }

    fun testConstantShowsItsValue() {
        myFixture.configureByText("main.asm", "screen  = \$0c00\nstart   sta s<caret>\n")
        val screen = myFixture.completeBasic().orEmpty().single { it.lookupString == "screen" }
        val presentation = com.intellij.codeInsight.lookup.LookupElementPresentation.renderElement(screen)
        assertEquals(" = \$0c00", presentation.tailText)
        assertEquals("constant", presentation.typeText)
    }

    fun testInstructionsAndMacrosAtStatementStart() {
        myFixture.addFileToProject("macros.inc", "        mac pushregs\n        pha\n        endm\n")
        val items = complete("        include \"macros.inc\"\n        p<caret>\n")
        assertContainsElements(items, "pha", "php", "pla", "plp", "processor", "pushregs")
    }

    fun testUpperCaseWhenTypedInUpperCase() {
        val items = complete("        LD<caret>\n")
        assertContainsElements(items, "LDA", "LDX", "LDY")
    }

    private val symbols = "screen  = \$0c00\nstart   rts\n"

    fun testNothingRightAfterANumber() {
        for (operand in listOf("#0", "\$", "\$12", "%", "%01", "'A", "0x")) {
            assertEmpty(operand, complete("$symbols        lda $operand<caret>\n"))
        }
    }

    fun testNothingAfterACommaInAnInstruction() {
        for (operand in listOf("\$1299,", "(\$12,", "(\$12),", "screen, ")) {
            assertEmpty(operand, complete("$symbols        lda $operand<caret>\n"))
        }
    }

    fun testSymbolsAfterImmediateAndByteOperators() {
        for (operand in listOf("#", "#<", "#>", "")) {
            assertContainsElements(complete("$symbols        lda $operand<caret>\n"), "screen", "start")
        }
    }

    fun testSymbolsAfterACommaInDataAndMacroCalls() {
        assertContainsElements(complete("$symbols        dc.b 1,<caret>\n"), "screen", "start")
        assertContainsElements(
            complete("        mac twice\n        endm\n$symbols        twice 1,<caret>\n"),
            "screen", "start",
        )
    }

    fun testNoInstructionsInOperands() {
        val items = complete("start   lda #0\n        jmp <caret>\n")
        assertContainsElements(items, "start")
        assertDoesntContain(items, "lda", "rts")
    }
}
