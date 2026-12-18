package org.dasm.psi.impl

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.icons.AllIcons
import com.intellij.lang.ASTNode
import com.intellij.navigation.ItemPresentation
import com.intellij.psi.PsiElement
import org.dasm.psi.DasmElementFactory
import org.dasm.psi.DasmNamedElement
import javax.swing.Icon

/** Name of a `MAC name` definition. */
abstract class DasmMacroNameMixin(node: ASTNode) : ASTWrapperPsiElement(node), DasmNamedElement {
    override fun getNameIdentifier(): PsiElement? = firstChild

    override fun getName(): String? = firstChild?.text

    override fun setName(name: String): PsiElement {
        firstChild.replace(DasmElementFactory.createMacroNameToken(project, name))
        return this
    }

    override fun getIcon(flags: Int): Icon = MACRO_ICON

    override fun getPresentation(): ItemPresentation = object : ItemPresentation {
        override fun getPresentableText(): String? = name
        override fun getLocationString(): String? = containingFile?.name
        override fun getIcon(unused: Boolean): Icon = MACRO_ICON
    }

    companion object {
        val MACRO_ICON: Icon = AllIcons.Nodes.Annotationtype
    }
}
