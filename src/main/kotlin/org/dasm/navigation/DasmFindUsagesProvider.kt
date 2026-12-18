package org.dasm.navigation

import com.intellij.lang.cacheBuilder.DefaultWordsScanner
import com.intellij.lang.cacheBuilder.WordsScanner
import com.intellij.lang.findUsages.FindUsagesProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.TokenSet
import org.dasm.lexer.DasmLexerAdapter
import org.dasm.psi.DasmLabelDef
import org.dasm.psi.DasmLabelKind
import org.dasm.psi.DasmMacroName
import org.dasm.psi.DasmNamedElement
import org.dasm.psi.DasmTokenSets
import org.dasm.psi.DasmTypes

class DasmFindUsagesProvider : FindUsagesProvider {
    override fun getWordsScanner(): WordsScanner = DefaultWordsScanner(
        DasmLexerAdapter(),
        TokenSet.create(DasmTypes.LABEL, DasmTypes.LOCAL_LABEL, DasmTypes.DOLLAR_LABEL, DasmTypes.IDENTIFIER),
        DasmTokenSets.COMMENTS,
        DasmTokenSets.STRINGS,
    )

    override fun canFindUsagesFor(element: PsiElement): Boolean = element is DasmNamedElement

    override fun getHelpId(element: PsiElement): String? = null

    override fun getType(element: PsiElement): String = when (element) {
        is DasmLabelDef -> DasmLabelKind.of(element).description
        is DasmMacroName -> "macro"
        else -> ""
    }

    override fun getDescriptiveName(element: PsiElement): String = (element as? DasmNamedElement)?.name ?: ""

    override fun getNodeText(element: PsiElement, useFullName: Boolean): String = getDescriptiveName(element)
}
