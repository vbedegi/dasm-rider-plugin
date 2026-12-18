package org.dasm.inspection

import com.intellij.codeInsight.intention.CustomizableIntentionAction
import com.intellij.codeInspection.LocalQuickFixAndIntentionActionOnPsiElement
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.dasm.psi.DasmAssignment
import org.dasm.psi.DasmLabelDef
import org.dasm.psi.DasmNames
import org.dasm.psi.DasmTypes

/**
 * Creates the label of an unresolved symbol on a new line right below the use, so it lands in the same
 * SUBROUTINE / `name$` scope. With a colon if most labels of the same kind in the file have one. The caret
 * ends up after the new label. No submenu in the Alt+Enter list (inspection options), so Enter applies it at once:
 * Rider opens an item's submenu as soon as the item is selected.
 */
class DasmCreateLabelFix(ref: PsiElement) : LocalQuickFixAndIntentionActionOnPsiElement(ref), CustomizableIntentionAction {
    private val name = ref.text

    override fun isShowSubmenu(): Boolean = false

    override fun getFamilyName(): String = "Create label"

    override fun getText(): String = "Create label '$name'"

    override fun invoke(project: Project, file: PsiFile, editor: Editor?, startElement: PsiElement, endElement: PsiElement) {
        val documents = PsiDocumentManager.getInstance(project)
        val document = documents.getDocument(file) ?: return
        val lineEnd = document.getLineEndOffset(document.getLineNumber(startElement.textOffset))
        val label = name + if (usesColons(file, name)) ":" else ""
        document.insertString(lineEnd, "\n$label")
        documents.commitDocument(document)
        if (editor != null && editor.document == document) editor.caretModel.moveToOffset(lineEnd + 1 + label.length)
    }

    private companion object {
        /** Whether most address labels of [name]'s kind (global / `.local` / `name$`) in [file] end with a colon. */
        fun usesColons(file: PsiFile, name: String): Boolean {
            val labels = PsiTreeUtil.findChildrenOfType(file, DasmLabelDef::class.java)
                .filter { PsiTreeUtil.skipWhitespacesAndCommentsForward(it) !is DasmAssignment }
            val sameKind = labels.filter { def -> def.name?.let { DasmNames.kind(it) } == DasmNames.kind(name) }
            val counted = sameKind.ifEmpty { labels }
            val withColon = counted.count { it.node.findChildByType(DasmTypes.COLON) != null }
            return withColon * 2 > counted.size
        }
    }
}
