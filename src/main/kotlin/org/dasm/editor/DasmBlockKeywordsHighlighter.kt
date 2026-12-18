package org.dasm.editor

import com.intellij.codeInsight.highlighting.HighlightUsagesHandlerBase
import com.intellij.codeInsight.highlighting.HighlightUsagesHandlerFactoryBase
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.elementType
import com.intellij.util.Consumer
import org.dasm.psi.DasmElseBranch
import org.dasm.psi.DasmFile
import org.dasm.psi.DasmIfBlock
import org.dasm.psi.DasmMacroDef
import org.dasm.psi.DasmRepeatBlock
import org.dasm.psi.DasmTypes

/**
 * With the caret on a block keyword, highlights the keywords of the same block: `mac`/`endm`, `if`/`else`/`endif`,
 * `repeat`/`repend` (like brace matching; also Ctrl+Shift+F7).
 */
class DasmBlockKeywordsHighlighterFactory : HighlightUsagesHandlerFactoryBase() {
    override fun createHighlightUsagesHandler(editor: Editor, file: PsiFile, target: PsiElement): HighlightUsagesHandlerBase<*>? {
        if (file !is DasmFile) return null
        val keywords = blockKeywords(target)
        if (keywords.size < 2) return null
        return object : HighlightUsagesHandlerBase<PsiElement>(editor, file) {
            override fun getTargets(): List<PsiElement> = listOf(target)

            override fun selectTargets(targets: List<PsiElement>, selectionConsumer: Consumer<in List<PsiElement>>) =
                selectionConsumer.consume(targets)

            override fun computeUsages(targets: List<PsiElement>) {
                keywords.forEach { addOccurrence(it) }
            }
        }
    }

    companion object {
        private val DIRECTIVES = TokenSet.create(DasmTypes.DIRECTIVE)

        /** The keywords of the block whose keyword [token] is, in order; empty if it is not a block keyword. */
        fun blockKeywords(token: PsiElement): List<PsiElement> {
            if (token.elementType != DasmTypes.DIRECTIVE) return emptyList()
            val parent = token.parent
            val block = when {
                parent is DasmMacroDef || parent is DasmIfBlock || parent is DasmRepeatBlock -> parent
                parent is DasmElseBranch && parent.parent is DasmIfBlock -> parent.parent
                else -> return emptyList()
            }
            // The block's own keywords are its direct DIRECTIVE children (nested blocks are child elements);
            // ELSE is in the else branch.
            fun direct(e: PsiElement) = e.node.getChildren(DIRECTIVES).map { it.psi }
            val own = direct(block)
            val elseKeyword = block.children.filterIsInstance<DasmElseBranch>().flatMap(::direct)
            return (own + elseKeyword).sortedBy { it.textRange.startOffset }
        }
    }
}
