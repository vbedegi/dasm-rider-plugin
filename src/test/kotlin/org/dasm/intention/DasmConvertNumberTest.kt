package org.dasm.intention

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class DasmConvertNumberTest : BasePlatformTestCase() {
    /** The "Convert to" actions offered at the caret. */
    private fun offered(text: String): List<String> {
        myFixture.configureByText("main.asm", text)
        return myFixture.availableIntentions.map { it.text }.filter { it.startsWith("Convert to") }.sorted()
    }

    private fun convert(text: String, action: String, expected: String) {
        myFixture.configureByText("main.asm", text)
        myFixture.launchAction(myFixture.findSingleIntention(action))
        myFixture.checkResult(expected)
    }

    fun testDecimal() = assertEquals(
        listOf("Convert to binary (%11111111)", "Convert to hex (\$ff)"), offered("        lda #25<caret>5\n"),
    )

    fun testHexToDecimal() = convert("        lda \$f<caret>f\n", "Convert to decimal (255)", "        lda 255\n")

    fun testHexIsNotOfferedForHex() = assertEquals(
        listOf("Convert to binary (%0000110000000000)", "Convert to decimal (3072)"), offered("        sta \$0c<caret>00\n"),
    )

    fun testBinaryToHexPadded() = convert("        lda #%101<caret>\n", "Convert to hex (\$05)", "        lda #\$05\n")

    fun testOctal() = convert("        lda #01<caret>7\n", "Convert to decimal (15)", "        lda #15\n")

    /** With the code style's "keep" hex case, the file's own case is used. */
    fun testHexCaseFollowsTheFile() = convert(
        "        sta \$FF09\n        lda #25<caret>5\n", "Convert to hex (\$FF)", "        sta \$FF09\n        lda #\$FF\n",
    )

    fun testCaretRightAfterTheNumber() = assertContainsElements(offered("        lda #255<caret>\n"), "Convert to hex (\$ff)")

    fun testNotInHexDirectiveData() = assertEmpty(offered("        hex 1a 4<caret>5\n"))

    fun testNoSubmenu() {
        myFixture.configureByText("main.asm", "        lda #25<caret>5\n")
        val action = com.intellij.codeInsight.intention.IntentionActionDelegate.unwrap(myFixture.findSingleIntention("Convert to hex"))
        assertFalse((action as com.intellij.codeInsight.intention.CustomizableIntentionAction).isShowSubmenu)
    }
}
