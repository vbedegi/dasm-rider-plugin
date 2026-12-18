package org.dasm.psi.impl

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiReference
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import org.dasm.resolve.DasmMacroReference

/** The macro name in a macro call. */
abstract class DasmMacroRefMixin(node: ASTNode) : ASTWrapperPsiElement(node) {
    /** One instance per element (cached until the file changes), so ResolveCache can reuse results. */
    override fun getReference(): PsiReference = CachedValuesManager.getCachedValue(this) {
        CachedValueProvider.Result.create(DasmMacroReference(this), this)
    }

    override fun getReferences(): Array<PsiReference> = arrayOf(reference)
}
