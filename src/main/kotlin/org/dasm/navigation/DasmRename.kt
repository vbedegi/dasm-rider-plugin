package org.dasm.navigation

import com.intellij.lang.refactoring.NamesValidator
import com.intellij.openapi.project.Project
import com.intellij.patterns.ElementPattern
import com.intellij.patterns.PlatformPatterns
import com.intellij.psi.PsiElement
import com.intellij.refactoring.rename.RenameInputValidator
import com.intellij.refactoring.rename.RenamePsiElementProcessor
import com.intellij.util.ProcessingContext
import org.dasm.lexer.DasmKeywords
import org.dasm.psi.DasmLabelDef
import org.dasm.psi.DasmMacroName
import org.dasm.psi.DasmNamedElement
import org.dasm.psi.DasmNames
import org.dasm.resolve.DasmResolver

/**
 * Valid dasm names: one label token at column 0 (`foo`, `.loop`, `1$`, `a.b`). The platform default
 * only accepts Java identifiers, which would reject `.loop` and `1$`.
 */
class DasmNamesValidator : NamesValidator {
    override fun isKeyword(name: String, project: Project?): Boolean = false

    override fun isIdentifier(name: String, project: Project?): Boolean = DasmNames.isValidName(name)
}

/**
 * A rename must keep the kind of name: `.local` stays `.local`, `name$` stays `name$`, a global stays global
 * (otherwise its scope changes and references break). Macro names must not be mnemonics or directives.
 */
class DasmRenameInputValidator : RenameInputValidator {
    override fun getPattern(): ElementPattern<out PsiElement> = PlatformPatterns.psiElement(DasmNamedElement::class.java)

    override fun isInputValid(newName: String, element: PsiElement, context: ProcessingContext): Boolean {
        if (!DasmNames.isValidName(newName)) return false
        val oldName = (element as? DasmNamedElement)?.name ?: return true
        return when (element) {
            is DasmMacroName -> DasmNames.isGlobal(newName) && !DasmKeywords.isKeyword(newName)
            else -> DasmNames.kind(oldName) == DasmNames.kind(newName)
        }
    }
}

/** Renames every definition of the same symbol together (e.g. all `xx SET …` lines). */
class DasmRenamePsiElementProcessor : RenamePsiElementProcessor() {
    override fun canProcessElement(element: PsiElement): Boolean = element is DasmLabelDef

    override fun prepareRenaming(element: PsiElement, newName: String, allRenames: MutableMap<PsiElement, String>) {
        for (other in DasmResolver.sameSymbolDefinitions(element as DasmLabelDef)) {
            if (other != element) allRenames[other] = newName
        }
    }
}
