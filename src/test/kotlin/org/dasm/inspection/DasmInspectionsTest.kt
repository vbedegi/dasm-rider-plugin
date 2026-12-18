package org.dasm.inspection

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.dasm.DasmFileType

class DasmInspectionsTest : BasePlatformTestCase() {
    override fun getTestDataPath(): String = "src/test/testData"

    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(DasmUnresolvedSymbolInspection(), DasmUnknownInstructionInspection(), DasmDuplicateLabelInspection())
    }

    /** Checks the `<warning>` markup in [text]; a PROCESSOR line makes it a main file, not a library. */
    private fun check(text: String) {
        myFixture.configureByText("main.asm", "        processor 6502\n$text")
        myFixture.checkHighlighting(true, false, false)
    }

    fun testUnresolvedSymbol() = check(
        "start   lda <warning descr=\"Unresolved symbol 'missing'\">missing</warning>\n        jmp start\n",
    )

    fun testUnresolvedLocalFromAnotherSubroutine() = check(
        "one     subroutine\n.loop   dex\ntwo     subroutine\n        bne <warning descr=\"Unresolved symbol '.loop'\">.loop</warning>\n",
    )

    fun testRegistersAndExistenceTestsAreNotReported() = check(
        "        asl a\n        lda \$10,x\n        sta (\$fb),y\n        ifconst DEBUG\n        nop\n        endif\n" +
            "        ifnconst DEBUG\n        nop\n        endif\n",
    )

    fun testNamesBuiltWithMacroArgumentsAreNotReported() = check(
        "        mac setptr\n        lda #<ptr{1}\n        endm\n",
    )

    fun testSymbolsFromIncludedFiles() {
        myFixture.addFileToProject("defs.inc", "COLOR = \$ff15\n")
        check("        include \"defs.inc\"\n        sta COLOR\n")
    }

    /** An include file that uses symbols of the program including it isn't reported, even opened alone. */
    fun testLibraryFileIsNotReported() {
        myFixture.configureByText("lib.inc", "        lda ipopa\n        mymacro\n.l      bne <warning descr=\"Unresolved symbol '.x'\">.x</warning>\n")
        myFixture.checkHighlighting(true, false, false)
    }

    fun testUnknownInstruction() = check(
        "        <warning descr=\"Unknown instruction or macro 'ldaa'\">ldaa</warning> #1\n        mac known\n        nop\n        endm\n        known\n",
    )

    fun testOtherProcessorIsNotChecked() {
        myFixture.configureByText("main.asm", "        processor 6803\n        ldaa #1\n")
        myFixture.checkHighlighting(true, false, false)
    }

    fun testDuplicateLabel() = check(
        "<warning descr=\"Label 'start' is also defined at main.asm:4\">start</warning>   nop\n        nop\n" +
            "<warning descr=\"Label 'start' is also defined at main.asm:2\">start</warning>   rts\n",
    )

    fun testRedefinitionsConditionalsAndLocalsAreNotDuplicates() = check(
        "count   set 1\ncount   set 2\nsize    = 3\n" +
            "        if count\nentry   nop\n        else\nentry   rts\n        endif\n" +
            "one     subroutine\n.loop   dex\ntwo     subroutine\n.loop   dey\n" +
            "        mac twice\n.l      nop\n        endm\n",
    )

    /** Applies "Create label" on the use at the caret; [expected] includes the caret after the new label. */
    private fun createLabel(text: String, expected: String) {
        myFixture.configureByText("main.asm", "        processor 6502\n$text")
        myFixture.launchAction(myFixture.findSingleIntention("Create label"))
        myFixture.checkResult("        processor 6502\n$expected")
    }

    fun testCreateLabelBelowTheUse() = createLabel(
        "start   jmp non_<caret>existing\n        nop\n",
        "start   jmp non_existing\nnon_existing<caret>\n        nop\n",
    )

    fun testCreateLabelWithColonLikeTheFile() = createLabel(
        "start:  jmp done\nloop:   jmp ne<caret>xt\n",
        "start:  jmp done\nloop:   jmp next\nnext:<caret>\n",
    )

    /** Locals follow the file's locals: no colon here, though the globals have one. */
    fun testCreateLocalLabel() = createLabel(
        "start:  subroutine\n.wait   dey\n        bne .do<caret>ne\n        rts\n",
        "start:  subroutine\n.wait   dey\n        bne .done\n.done<caret>\n        rts\n",
    )

    fun testCreateLabelOnLastLineWithoutNewline() = createLabel(
        "        jmp now<caret>here",
        "        jmp nowhere\nnowhere<caret>",
    )

    /** No inspection-options submenu: Rider opens it on selection, and Enter would no longer apply the fix. */
    fun testCreateLabelHasNoSubmenu() {
        myFixture.configureByText("main.asm", "        processor 6502\n        jmp now<caret>here\n")
        val fix = com.intellij.codeInsight.intention.IntentionActionDelegate.unwrap(myFixture.findSingleIntention("Create label"))
        assertFalse((fix as com.intellij.codeInsight.intention.CustomizableIntentionAction).isShowSubmenu)
    }

    fun testNoCreateLabelForDefinedSymbol() {
        myFixture.configureByText("main.asm", "        processor 6502\nstart   jmp st<caret>art\n")
        assertEmpty(myFixture.filterAvailableIntentions("Create label"))
    }

    /** The "Change to" fixes offered at the caret, in order. */
    private fun changeTo(text: String): List<String> {
        myFixture.configureByText("main.asm", "        processor 6502\n$text")
        return myFixture.availableIntentions.map { it.text }.filter { it.startsWith("Change to") }
    }

    private fun applyChangeTo(text: String, fix: String, expected: String) {
        myFixture.configureByText("main.asm", "        processor 6502\n$text")
        myFixture.launchAction(myFixture.findSingleIntention(fix))
        myFixture.checkResult("        processor 6502\n$expected")
    }

    fun testChangeToSimilarLabel() = applyChangeTo(
        "loop    dex\n        bne lop<caret>\n", "Change to 'loop'", "loop    dex\n        bne loop\n",
    )

    fun testChangeToDifferentCase() = assertEquals(
        listOf("Change to 'Screen'"), changeTo("Screen  = \$0c00\n        sta scre<caret>en\n"),
    )

    fun testNoChangeToLocalOfAnotherSubroutine() = assertEmpty(
        changeTo("one     subroutine\n.loop   dex\ntwo     subroutine\n        bne .lo<caret>p\n"),
    )

    fun testNoChangeToFarName() = assertEmpty(changeTo("loop    dex\n        bne xyz<caret>zy\n"))

    fun testChangeToMnemonic() = applyChangeTo("        ld<caret>aa #1\n", "Change to 'lda'", "        lda #1\n")

    fun testChangeToMnemonicKeepsUpperCase() = applyChangeTo("        LD<caret>AA #1\n", "Change to 'LDA'", "        LDA #1\n")

    /** At most three, documented opcodes first: `stz` (65C02) is as close but left out. */
    fun testChangeToDocumentedMnemonicsFirst() = assertSameElements(
        changeTo("        st<caret>b \$10\n"), "Change to 'sta'", "Change to 'stx'", "Change to 'sty'",
    )

    fun testChangeToMacroOrDirective() {
        assertContainsElements(changeTo("        mac setptr\n        endm\n        setp<caret>rt\n"), "Change to 'setptr'")
        assertContainsElements(changeTo("        inl<caret>cude \"x.inc\"\n"), "Change to 'include'")
    }

    /** The user's real sources assemble without errors, so none of the warnings may appear there. */
    fun testNoWarningsOnRealSources() {
        val root = myFixture.copyDirectoryToProject("real", "real")
        val problems = mutableListOf<String>()
        var files = 0
        VfsUtilCore.iterateChildrenRecursively(root, null) { vf ->
            if (vf.fileType == DasmFileType) {
                files++
                myFixture.configureFromExistingVirtualFile(vf)
                myFixture.doHighlighting(HighlightSeverity.WARNING).forEach { problems += "${vf.name}: ${it.description} (${it.text})" }
            }
            true
        }
        assertTrue("no real sources found", files >= 3)
        assertEmpty(problems.joinToString("\n"), problems)
    }
}
