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
