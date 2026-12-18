package org.dasm.psi.impl

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.navigation.ItemPresentation
import com.intellij.psi.PsiElement
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import org.dasm.psi.DasmElementFactory
import org.dasm.psi.DasmLabelDef
import org.dasm.psi.DasmLabelKind
import org.dasm.psi.DasmNamedElement
import org.dasm.psi.DasmNames
import javax.swing.Icon

/** Column-0 label definition (also the name of `=`/EQU/SET constants). */
abstract class DasmLabelDefMixin(node: ASTNode) : ASTWrapperPsiElement(node), DasmNamedElement {
    override fun getNameIdentifier(): PsiElement? = firstChild

    override fun getName(): String? = firstChild?.text

    override fun setName(name: String): PsiElement {
        firstChild.replace(DasmElementFactory.createLabelToken(project, name))
        return this
    }

    override fun getTextOffset(): Int = firstChild?.textOffset ?: super.getTextOffset()

    /** Local (`.x`) and dollar (`x$`) labels are only visible in their own file. */
    override fun getUseScope(): SearchScope {
        val name = name ?: return super.getUseScope()
        return if (DasmNames.isGlobal(name)) super.getUseScope() else LocalSearchScope(containingFile)
    }

    override fun getIcon(flags: Int): Icon = DasmLabelKind.of(this as DasmLabelDef).icon

    override fun getPresentation(): ItemPresentation = object : ItemPresentation {
        override fun getPresentableText(): String? = name
        override fun getLocationString(): String? = containingFile?.name
        override fun getIcon(unused: Boolean): Icon = this@DasmLabelDefMixin.getIcon(0)
    }
}
