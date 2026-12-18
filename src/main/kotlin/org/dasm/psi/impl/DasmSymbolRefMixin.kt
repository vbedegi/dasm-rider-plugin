package org.dasm.psi.impl

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiReference
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import org.dasm.psi.DasmNames
import org.dasm.resolve.DasmSymbolReference

/** A symbol used in operands: label, constant, `.local` or `name$`. */
abstract class DasmSymbolRefMixin(node: ASTNode) : ASTWrapperPsiElement(node) {
    /** One instance per element (cached until the file changes), so ResolveCache can reuse results. */
    override fun getReference(): PsiReference? = CachedValuesManager.getCachedValue(this) {
        CachedValueProvider.Result.create(if (DasmNames.isSpecial(text)) null else DasmSymbolReference(this), this)
    }

    override fun getReferences(): Array<PsiReference> = reference?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY
}
