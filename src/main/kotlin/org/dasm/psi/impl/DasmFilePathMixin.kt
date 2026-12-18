package org.dasm.psi.impl

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiReference
import org.dasm.resolve.DasmFileReference

/** The path of INCLUDE / INCBIN / INCDIR, quoted or not. */
abstract class DasmFilePathMixin(node: ASTNode) : ASTWrapperPsiElement(node) {
    /** Path without quotes. */
    val path: String
        get() = if (text.startsWith("\"")) text.removePrefix("\"").removeSuffix("\"") else text

    override fun getReference(): PsiReference? = if (path.isNotBlank()) DasmFileReference(this) else null

    override fun getReferences(): Array<PsiReference> = reference?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY
}
