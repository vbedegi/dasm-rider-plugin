package org.dasm.structure

import com.intellij.ide.structureView.StructureViewModel
import com.intellij.ide.structureView.StructureViewModelBase
import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder
import com.intellij.ide.util.treeView.smartTree.SortableTreeElement
import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.lang.PsiStructureViewFactory
import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.editor.Editor
import com.intellij.psi.NavigatablePsiElement
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import org.dasm.psi.DasmFile
import org.dasm.psi.DasmLabelDef
import org.dasm.psi.DasmMacroDef
import org.dasm.psi.DasmMacroName
import org.dasm.psi.DasmNames

class DasmStructureViewFactory : PsiStructureViewFactory {
    override fun getStructureViewBuilder(psiFile: PsiFile) = object : TreeBasedStructureViewBuilder() {
        override fun createStructureViewModel(editor: Editor?): StructureViewModel = DasmStructureViewModel(psiFile, editor)
    }
}

class DasmStructureViewModel(file: PsiFile, editor: Editor?) :
    StructureViewModelBase(file, editor, DasmStructureViewElement(file as NavigatablePsiElement)),
    StructureViewModel.ElementInfoProvider {

    init {
        withSuitableClasses(DasmLabelDef::class.java, DasmMacroName::class.java)
    }

    override fun isAlwaysShowsPlus(element: StructureViewTreeElement): Boolean = false

    override fun isAlwaysLeaf(element: StructureViewTreeElement): Boolean = element.value !is DasmFile
}

/**
 * One node: the file (root), or a global label / subroutine / constant / macro, in file order.
 * Local labels and anything inside macro bodies are left out.
 */
class DasmStructureViewElement(private val element: NavigatablePsiElement) : StructureViewTreeElement, SortableTreeElement {
    override fun getValue(): Any = element

    override fun navigate(requestFocus: Boolean) = element.navigate(requestFocus)

    override fun canNavigate(): Boolean = element.canNavigate()

    override fun canNavigateToSource(): Boolean = element.canNavigateToSource()

    override fun getAlphaSortKey(): String = element.name ?: ""

    override fun getPresentation(): ItemPresentation = element.presentation ?: com.intellij.ide.projectView.PresentationData()

    override fun getChildren(): Array<TreeElement> =
        if (element is DasmFile) entries(element).map { DasmStructureViewElement(it) }.toTypedArray() else emptyArray()

    companion object {
        fun entries(file: PsiElement): List<NavigatablePsiElement> {
            val out = mutableListOf<NavigatablePsiElement>()
            fun walk(parent: PsiElement) {
                for (child in parent.children) {
                    when (child) {
                        is DasmMacroDef -> child.macroName?.let { out += it }
                        is DasmLabelDef -> if (child.name?.let(DasmNames::isGlobal) == true) out += child
                        else -> walk(child) // IF / REPEAT blocks
                    }
                }
            }
            walk(file)
            return out
        }
    }
}
