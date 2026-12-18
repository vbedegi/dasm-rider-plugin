package org.dasm.inspection

import com.intellij.codeInsight.intention.CustomizableIntentionAction
import com.intellij.codeInspection.LocalQuickFixAndIntentionActionOnPsiElement
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import org.dasm.lexer.DasmKeywords
import org.dasm.psi.DasmFile
import org.dasm.psi.DasmMacroRef
import org.dasm.psi.DasmSymbolRef
import org.dasm.resolve.DasmResolver

/**
 * "Change to 'x'": replaces a misspelt symbol or instruction with a similar known one. No submenu in the
 * Alt+Enter list, like [DasmCreateLabelFix].
 */
class DasmChangeToFix(element: PsiElement, private val replacement: String) :
    LocalQuickFixAndIntentionActionOnPsiElement(element), CustomizableIntentionAction {

    override fun isShowSubmenu(): Boolean = false

    override fun getFamilyName(): String = "Change to a similar name"

    override fun getText(): String = "Change to '$replacement'"

    override fun invoke(project: Project, file: PsiFile, editor: Editor?, startElement: PsiElement, endElement: PsiElement) {
        val documents = PsiDocumentManager.getInstance(project)
        val document = documents.getDocument(file) ?: return
        val range = startElement.textRange
        document.replaceString(range.startOffset, range.endOffset, replacement)
        documents.commitDocument(document)
    }
}

/** Known names close to a misspelt one: at most [MAX] suggestions, closest first. */
internal object DasmSimilarNames {
    private const val MAX = 3

    /** Symbols visible at [ref] (same scope rules as navigation) close to its text. */
    fun forSymbol(ref: DasmSymbolRef): List<String> {
        val typed = ref.text
        val candidates = DasmResolver.visibleSymbols(ref).mapNotNull { it.name }.distinct()
        return closest(typed, candidates) { 0 }
    }

    /**
     * Mnemonics, directives and macros close to the statement word of [ref]: documented 6502 opcodes first, then
     * macros, directives, other opcodes. The typed case and a leading "." are kept.
     */
    fun forInstruction(ref: DasmMacroRef): List<String> {
        val text = ref.text
        val dot = if (text.startsWith(".")) "." else ""
        val typed = text.removePrefix(".")
        val upper = typed.any { it.isLetter() } && typed == typed.uppercase()
        val macros = (ref.containingFile as? DasmFile)?.let { DasmResolver.visibleMacros(it) }.orEmpty().mapNotNull { it.name }
        fun rank(word: String) = when {
            word in DasmKeywords.DOCUMENTED_MNEMONICS -> 0
            word in macros -> 1
            word in DasmKeywords.DIRECTIVES -> 2
            else -> 3
        }
        val keywords = DasmKeywords.MNEMONICS + DasmKeywords.DIRECTIVES
        return closest(typed.lowercase(), keywords + macros, ::rank).map { word ->
            dot + if (upper && word in keywords) word.uppercase() else word
        }
    }

    /**
     * The candidates within reach of [typed], closest first ([rank] breaks ties): a different case only counts
     * as closest; otherwise up to 1 edit for names of up to 4 characters, 2 for longer ones. Edits are inserts,
     * deletes, changes and swaps of two neighbours.
     */
    private fun closest(typed: String, candidates: Collection<String>, rank: (String) -> Int): List<String> {
        val limit = if (typed.length <= 4) 1 else 2
        return candidates.asSequence()
            .filter { it != typed }
            .map { it to distance(it.lowercase(), typed.lowercase()) }    // 0: differs in case only
            .filter { (_, d) -> d <= limit }
            .sortedWith(compareBy<Pair<String, Int>> { it.second }.thenBy { rank(it.first) }.thenBy { it.first })
            .map { it.first }
            .take(MAX)
            .toList()
    }

    /** Edit distance with swaps of two neighbours (optimal string alignment). */
    fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
            }
        }
        return d[a.length][b.length]
    }
}
