package org.dasm.navigation

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.dasm.psi.DasmLabelDef
import org.dasm.psi.DasmMacroName
import org.dasm.psi.DasmNamedElement

class DasmNavigationTest : BasePlatformTestCase() {
    private fun resolveAtCaret(): PsiElement? = myFixture.getReferenceAtCaretPositionWithAssertion().resolve()

    /** Resolves the reference at the caret and checks it lands on the definition marked by [defMarker]. */
    private fun assertResolvesTo(file: PsiFile, defMarker: String, name: String) {
        val target = resolveAtCaret()
        assertNotNull("reference does not resolve", target)
        target as DasmNamedElement
        assertEquals(name, target.name)
        assertEquals(file.name, target.containingFile.name)
        val expectedOffset = file.text.indexOf(defMarker)
        assertTrue("marker '$defMarker' not found", expectedOffset >= 0)
        assertEquals("resolved to the wrong definition", expectedOffset, target.textOffset)
    }

    // --- global labels and constants

    fun testGlobalLabel() {
        val file = myFixture.configureByText("main.asm", "start   lda #0\n        jmp sta<caret>rt\n")
        assertResolvesTo(file, "start", "start")
    }

    fun testEquConstant() {
        val file = myFixture.configureByText("main.asm", "count   equ 40\n        ldx #cou<caret>nt\n")
        assertResolvesTo(file, "count", "count")
    }

    fun testEqConstant() {
        val file = myFixture.configureByText("main.asm", "SCREEN = \$0c00\n        sta SCR<caret>EEN,x\n")
        assertResolvesTo(file, "SCREEN", "SCREEN")
    }

    fun testUnknownSymbolDoesNotResolve() {
        myFixture.configureByText("main.asm", "        jmp nowh<caret>ere\n")
        assertNull(resolveAtCaret())
    }

    // --- includes

    fun testCrossFileViaIncdir() {
        val defs = myFixture.addFileToProject("inc/defs.asm", "SCREEN = \$0c00\n")
        myFixture.configureByText(
            "main.asm",
            "        incdir \"inc\"\n        include \"defs.asm\"\n        sta SCR<caret>EEN\n",
        )
        assertResolvesTo(defs, "SCREEN", "SCREEN")
    }

    fun testTransitiveInclude() {
        myFixture.addFileToProject("b.asm", "        include \"c.asm\"\n")
        val c = myFixture.addFileToProject("c.asm", "deep    rts\n")
        myFixture.configureByText("a.asm", "        include \"b.asm\"\n        jsr de<caret>ep\n")
        assertResolvesTo(c, "deep", "deep")
    }

    fun testIncludeCycleDoesNotHang() {
        val b = myFixture.addFileToProject("b.asm", "        include \"a.asm\"\nfromb   rts\n")
        myFixture.configureByText("a.asm", "        include \"b.asm\"\n        jsr from<caret>b\n        jsr nowhere\n")
        assertResolvesTo(b, "fromb", "fromb")
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("nowhere") + 2)
        assertNull(resolveAtCaret())
    }

    /** A shared include (macros.inc) uses symbols defined by the file that includes it. */
    fun testIncludedFileSeesIncluderSymbols() {
        val main = myFixture.addFileToProject("demo/main.asm", "ipopa = \$d0\n        include \"..\\macros.inc\"\n")
        myFixture.configureFromExistingVirtualFile(
            myFixture.addFileToProject("macros.inc", "        mac ipopregs\n        lda ipo<caret>pa\n        endm\n").virtualFile,
        )
        assertResolvesTo(main, "ipopa", "ipopa")
    }

    fun testIncludePathNavigatesToFile() {
        myFixture.addFileToProject("defs.asm", "X = 1\n")
        myFixture.configureByText("main.asm", "        include \"de<caret>fs.asm\"\n")
        val target = resolveAtCaret()
        assertTrue(target is PsiFile)
        assertEquals("defs.asm", (target as PsiFile).name)
    }

    fun testIncludePathViaIncdir() {
        myFixture.addFileToProject("inc/defs.asm", "X = 1\n")
        myFixture.configureByText("main.asm", "        incdir \"inc\"\n        include \"de<caret>fs.asm\"\n")
        assertEquals("defs.asm", (resolveAtCaret() as PsiFile).name)
    }

    fun testWindowsSeparatorInPath() {
        myFixture.addFileToProject("inc/defs.asm", "X = 1\n")
        myFixture.configureByText("main.asm", "        include \"inc\\de<caret>fs.asm\"\n")
        assertEquals("defs.asm", (resolveAtCaret() as PsiFile).name)
    }

    // --- local scopes

    fun testLocalLabelPerSubroutine() {
        val text = """
            |first   subroutine
            |.loop   dex
            |        bne .loop
            |second  subroutine
            |.loop   dey
            |        bne .lo<caret>op
            |""".trimMargin()
        val file = myFixture.configureByText("main.asm", text)
        val secondDef = file.text.indexOf(".loop   dey")
        assertEquals(secondDef, resolveAtCaret()!!.textOffset)

        myFixture.editor.caretModel.moveToOffset(file.text.indexOf("bne .loop") + 6)
        assertEquals(file.text.indexOf(".loop   dex"), resolveAtCaret()!!.textOffset)
    }

    fun testLocalLabelNotVisibleInOtherSubroutine() {
        myFixture.configureByText("main.asm", "first   subroutine\n.only   rts\nsecond  subroutine\n        jmp .on<caret>ly\n")
        assertNull(resolveAtCaret())
    }

    fun testLocalLabelInsideMacro() {
        val text = """
            |.l01    nop
            |        mac inc16
            |        inc {1}
            |        bne .l<caret>01
            |        inc {1}+1
            |.l01
            |        endm
            |""".trimMargin()
        val file = myFixture.configureByText("main.asm", text)
        assertEquals(file.text.lastIndexOf(".l01"), resolveAtCaret()!!.textOffset)
    }

    fun testDollarLabelBetweenGlobalLabels() {
        val text = """
            |first   nop
            |1$      dex
            |        bne 1$
            |second  nop
            |1$      dey
            |        bne 1<caret>$
            |""".trimMargin()
        val file = myFixture.configureByText("main.asm", text)
        assertEquals(file.text.indexOf("1$      dey"), resolveAtCaret()!!.textOffset)
    }

    /** `=`/EQU/SET lines do not start a new `name$` scope (dasm: no programlabel() call). */
    fun testDollarScopeNotResetByConstant() {
        val text = "first   nop\n1$      dex\nCONST = 5\n        bne 1<caret>$\n"
        val file = myFixture.configureByText("main.asm", text)
        assertEquals(file.text.indexOf("1$"), resolveAtCaret()!!.textOffset)
    }

    // --- macros

    fun testMacroCallResolvesToDefinition() {
        val file = myFixture.configureByText("main.asm", "        mac add16\n        clc\n        endm\n        add<caret>16 ptr\n")
        val target = resolveAtCaret()
        assertTrue(target is DasmMacroName)
        assertEquals(file.text.indexOf("add16"), target!!.textOffset)
    }

    fun testSetRedefinitionsAllResolve() {
        myFixture.configureByText("main.asm", "xx      set 0\nxx      set xx+1\n        lda #x<caret>x\n")
        val ref = myFixture.getReferenceAtCaretPositionWithAssertion() as PsiPolyVariantReference
        assertEquals(2, ref.multiResolve(false).size)
    }

    // --- find usages

    fun testFindUsagesIncludesIncludingFiles() {
        myFixture.addFileToProject("main.asm", "        include \"lib.asm\"\n        jsr routine\n        jmp routine\n")
        myFixture.configureByText("lib.asm", "rou<caret>tine  rts\n        jmp routine\n")
        val usages = myFixture.findUsages(myFixture.elementAtCaret)
        assertEquals(3, usages.size)
        assertEquals(setOf("lib.asm", "main.asm"), usages.map { it.file!!.name }.toSet())
    }

    fun testFindUsagesOfLocalLabelStaysInBlock() {
        myFixture.configureByText(
            "main.asm",
            "a       subroutine\n.lo<caret>op   dex\n        bne .loop\nb       subroutine\n.loop   dey\n        bne .loop\n",
        )
        assertEquals(1, myFixture.findUsages(myFixture.elementAtCaret).size)
    }

    // --- rename

    fun testRenameGlobalLabelAcrossFiles() {
        val main = myFixture.addFileToProject("main.asm", "        include \"lib.asm\"\n        jsr routine\n")
        myFixture.configureByText("lib.asm", "rou<caret>tine  rts\n")
        myFixture.renameElementAtCaret("draw")
        myFixture.checkResult("draw  rts\n")
        assertEquals("        include \"lib.asm\"\n        jsr draw\n", main.text)
    }

    fun testRenameLocalLabelOnlyInOwnBlock() {
        myFixture.configureByText(
            "main.asm",
            "a       subroutine\n.lo<caret>op   dex\n        bne .loop\nb       subroutine\n.loop   dey\n        bne .loop\n",
        )
        myFixture.renameElementAtCaret(".next")
        myFixture.checkResult(
            "a       subroutine\n.next   dex\n        bne .next\nb       subroutine\n.loop   dey\n        bne .loop\n",
        )
    }

    fun testRenameMacro() {
        myFixture.configureByText("main.asm", "        mac ad<caret>d16\n        endm\n        add16 ptr\n")
        myFixture.renameElementAtCaret("addw")
        myFixture.checkResult("        mac addw\n        endm\n        addw ptr\n")
    }

    // --- structure view and Go to Symbol

    fun testStructureView() {
        val file = myFixture.configureByText(
            "main.asm",
            """
            |SCREEN  = ${'$'}0c00
            |        mac waitline
            |.w      nop
            |        endm
            |start   lda #0
            |.loop   dex
            |draw:   subroutine
            |        if 1
            |inner   nop
            |        endif
            |""".trimMargin(),
        )
        val root = org.dasm.structure.DasmStructureViewElement(file as com.intellij.psi.NavigatablePsiElement)
        val names = root.children.map { it.presentation.presentableText }
        assertEquals(listOf("SCREEN", "waitline", "start", "draw", "inner"), names)
    }

    fun testGotoSymbol() {
        myFixture.addFileToProject("lib.asm", "SCREEN = 1\n        mac waitline\n        endm\n.local nop\nroutine rts\n")
        myFixture.configureByText("main.asm", "start nop\n")
        val contributor = DasmChooseByNameContributor()
        val names = mutableSetOf<String>()
        val scope = com.intellij.psi.search.GlobalSearchScope.projectScope(project)
        contributor.processNames({ names.add(it); true }, scope, null)
        assertTrue(names.containsAll(listOf("SCREEN", "waitline", "routine", "start")))
        assertFalse(names.contains(".local"))

        val found = mutableListOf<Any>()
        contributor.processElementsWithName(
            "routine",
            { found.add(it); true },
            com.intellij.util.indexing.FindSymbolParameters.wrap("routine", scope),
        )
        assertEquals(1, found.size)
        assertTrue(found[0] is DasmLabelDef)
    }
}
