package org.dasm.navigation

import com.intellij.lang.LanguageNamesValidation
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.refactoring.rename.RenameInputValidatorRegistry
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.dasm.DasmLanguage
import org.dasm.psi.DasmLabelDef
import org.dasm.psi.DasmMacroName
import org.dasm.psi.DasmNamedElement

/** Cases from the scoping review. Fix 5 (one reference instance per element, for ResolveCache) has no test. */
class DasmScopingRulesTest : BasePlatformTestCase() {
    private fun resolveAtCaret() = myFixture.getReferenceAtCaretPositionWithAssertion().resolve()

    private fun multiResolveAtCaret() =
        (myFixture.getReferenceAtCaretPositionWithAssertion() as PsiPolyVariantReference).multiResolve(false)

    // 1. macro names are case-insensitive; calls may have a leading "." and a ".ext" suffix

    fun testMacroCallIsCaseInsensitive() {
        myFixture.configureByText("main.asm", "        mac Wait\n        endm\n        wa<caret>it\n")
        assertTrue(resolveAtCaret() is DasmMacroName)
    }

    fun testMacroCallWithDotAndExtension() {
        myFixture.configureByText("main.asm", "        mac wait\n        endm\n        .WA<caret>IT.w\n")
        assertTrue(resolveAtCaret() is DasmMacroName)
    }

    fun testFindUsagesOfMacroIgnoresCase() {
        myFixture.configureByText("main.asm", "        mac Wa<caret>it\n        endm\n        wait\n        WAIT 1\n        Wait\n")
        assertEquals(3, myFixture.findUsages(myFixture.elementAtCaret).size)
    }

    // 2. names valid in dasm must pass the platform's identifier check (used by the rename dialog)

    fun testNamesValidator() {
        for (ok in listOf("foo", ".loop", "1$", "loop$", "a.b", "x_1", "@at")) {
            assertTrue(ok, LanguageNamesValidation.isIdentifier(DasmLanguage, ok, project))
        }
        for (bad in listOf("", "foo bar", "#x", "1abc", "lda #1", "{1}")) {
            assertFalse(bad, LanguageNamesValidation.isIdentifier(DasmLanguage, bad, project))
        }
    }

    // 6. rename must keep the kind of name

    private fun renameAllowed(file: PsiFile, marker: String, newName: String): Boolean {
        myFixture.editor.caretModel.moveToOffset(file.text.indexOf(marker) + 1)
        val element = myFixture.elementAtCaret as DasmNamedElement
        val validator = RenameInputValidatorRegistry.getInputValidator(element) ?: return true
        return validator.value(newName)
    }

    fun testRenameKeepsKind() {
        val file = myFixture.configureByText(
            "main.asm",
            "glob    nop\n.loc    nop\n1$      nop\n        mac mymac\n        endm\n",
        )
        assertTrue(renameAllowed(file, ".loc", ".other"))
        assertFalse(renameAllowed(file, ".loc", "other"))
        assertTrue(renameAllowed(file, "glob", "other"))
        assertFalse(renameAllowed(file, "glob", "other$"))
        assertFalse(renameAllowed(file, "glob", ".other"))
        assertTrue(renameAllowed(file, "1$", "2$"))
        assertTrue(renameAllowed(file, "mymac", "othermac"))
        assertFalse(renameAllowed(file, "mymac", "lda"))
    }

    // 3. every SET definition of a symbol is renamed together

    fun testRenameRenamesAllSetDefinitions() {
        myFixture.configureByText("main.asm", "x<caret>x      set 0\nxx      set xx+1\n        lda #xx\n")
        myFixture.renameElementAtCaret("yy")
        myFixture.checkResult("yy      set 0\nyy      set yy+1\n        lda #yy\n")
    }

    // 4. two programs sharing an include do not see each other's symbols

    fun testSeparateProgramsDoNotLeak() {
        myFixture.addFileToProject("common.inc", "COMMON = 1\n")
        myFixture.addFileToProject("k1.asm", "Kernel  rts\n")
        myFixture.addFileToProject("k2.asm", "Kernel  rts\n")
        myFixture.addFileToProject("game2.asm", "        include \"common.inc\"\n        include \"k2.asm\"\n        jsr Kernel\n")
        myFixture.configureByText(
            "game1.asm",
            "        include \"common.inc\"\n        include \"k1.asm\"\n        jsr Ker<caret>nel\n        lda #COMMON\n",
        )
        val targets = multiResolveAtCaret().map { it.element!!.containingFile.name }
        assertEquals(listOf("k1.asm"), targets)
    }

    fun testSharedIncludeStillSeesBothPrograms() {
        myFixture.addFileToProject("game1.asm", "        include \"common.inc\"\nmain    rts\n")
        myFixture.addFileToProject("game2.asm", "        include \"common.inc\"\nmain    rts\n")
        myFixture.configureByText("common.inc", "        jmp ma<caret>in\n")
        assertEquals(setOf("game1.asm", "game2.asm"), multiResolveAtCaret().map { it.element!!.containingFile.name }.toSet())
    }

    // 7. words after SEG / LIST / TRACE / PROCESSOR are not symbols; unquoted include paths work

    fun testSegNameIsNotASymbol() {
        myFixture.configureByText("main.asm", "code    nop\n        seg.u co<caret>de\n")
        assertNull(myFixture.getReferenceAtCaretPosition())
    }

    fun testFindUsagesSkipsSegName() {
        myFixture.configureByText("main.asm", "co<caret>de    nop\n        seg code\n        jmp code\n")
        assertEquals(1, myFixture.findUsages(myFixture.elementAtCaret).size)
    }

    fun testUnquotedIncludePath() {
        myFixture.addFileToProject("vcs.inc", "VSYNC = 0\n")
        myFixture.configureByText("main.asm", "        include vcs.inc\n        sta VSY<caret>NC\n")
        assertEquals("vcs.inc", resolveAtCaret()!!.containingFile.name)
    }

    // 8. INCDIR is global in dasm: one declared in a sibling include also applies

    fun testIncdirFromSiblingInclude() {
        myFixture.addFileToProject("cfg.inc", "        incdir \"lib\"\n")
        myFixture.addFileToProject("lib/x.inc", "FROMLIB = 1\n")
        myFixture.configureByText(
            "main.asm",
            "        include \"cfg.inc\"\n        include \"x.inc\"\n        lda #FROM<caret>LIB\n",
        )
        assertEquals("x.inc", resolveAtCaret()!!.containingFile.name)
    }

    fun testResolveWhileIndexingDoesNotFail() {
        myFixture.addFileToProject("defs.asm", "OTHER = 1\n")
        myFixture.configureByText("main.asm", "local   nop\n        include \"defs.asm\"\n        jmp lo<caret>cal\n")
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            // same-file symbols still resolve; cross-file lookup is skipped until indexing ends
            assertTrue(resolveAtCaret() is DasmLabelDef)
        }
    }
}
