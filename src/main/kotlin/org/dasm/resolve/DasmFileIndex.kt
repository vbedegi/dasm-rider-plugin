package org.dasm.resolve

import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import org.dasm.psi.DasmLabelDef
import org.dasm.psi.DasmMacroDef
import org.dasm.psi.DasmMacroName
import org.dasm.psi.DasmNames
import org.dasm.psi.DasmSubroutineDirective

/**
 * Per-file tables used by resolution, rebuilt when the file changes:
 * definitions by name, and the offsets where `.local` and `name$` scopes start.
 */
class DasmFileIndex private constructor(file: PsiFile) {
    val labels: Map<String, List<DasmLabelDef>>

    /** Keyed by [DasmNames.macroDefinitionKey] (lowercase): macro names are case-insensitive. */
    val macros: Map<String, List<DasmMacroName>>

    /** Scope boundaries outside macros / inside each macro (key: macro, or null for top level). */
    private val localBoundaries: Map<DasmMacroDef?, List<Int>>
    private val dollarBoundaries: Map<DasmMacroDef?, List<Int>>

    init {
        val labelDefs = PsiTreeUtil.findChildrenOfType(file, DasmLabelDef::class.java)
        labels = labelDefs.filter { it.name != null }.groupBy { it.name!! }
        macros = PsiTreeUtil.findChildrenOfType(file, DasmMacroName::class.java)
            .filter { it.name != null }.groupBy { DasmNames.macroDefinitionKey(it.name!!) }

        // SUBROUTINE starts a new `.local` scope.
        localBoundaries = PsiTreeUtil.findChildrenOfType(file, DasmSubroutineDirective::class.java)
            .groupBy({ enclosingMacro(it) }, { it.textRange.startOffset })
        // Any non-local label that is not a constant (`=`/EQU/SET) starts a new `name$` scope.
        dollarBoundaries = labelDefs
            .filter { def -> def.name?.let { DasmNames.isGlobal(it) } == true && !isAssignment(def) }
            .groupBy({ enclosingMacro(it) }, { it.textRange.startOffset })
    }

    /** The `.local` scope containing [offset] (inside [macro], or top level). */
    fun localScope(macro: DasmMacroDef?, offset: Int): Scope = scope(localBoundaries, macro, offset)

    /** The `name$` scope containing [offset]. */
    fun dollarScope(macro: DasmMacroDef?, offset: Int): Scope = scope(dollarBoundaries, macro, offset)

    private fun scope(boundaries: Map<DasmMacroDef?, List<Int>>, macro: DasmMacroDef?, offset: Int): Scope {
        val starts = boundaries[macro].orEmpty()
        return Scope(macro, starts.lastOrNull { it <= offset } ?: -1)
    }

    /** A scope is identified by its macro (or none) and the offset of the boundary that opened it. */
    data class Scope(val macro: DasmMacroDef?, val start: Int)

    companion object {
        fun of(file: PsiFile): DasmFileIndex =
            CachedValuesManager.getCachedValue(file) { CachedValueProvider.Result.create(DasmFileIndex(file), file) }

        fun enclosingMacro(element: com.intellij.psi.PsiElement): DasmMacroDef? =
            PsiTreeUtil.getParentOfType(element, DasmMacroDef::class.java)

        private fun isAssignment(def: DasmLabelDef): Boolean =
            PsiTreeUtil.skipWhitespacesAndCommentsForward(def) is org.dasm.psi.DasmAssignment
    }
}
