package org.dasm.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import org.dasm.psi.DasmFile
import org.dasm.psi.DasmLabelDef
import org.dasm.psi.DasmMacroName
import org.dasm.psi.DasmNames

/**
 * Name resolution, following dasm's rules:
 * - `.name`: same file, same SUBROUTINE block (or same macro body);
 * - `name$`: same file, between the same two non-local labels (or same macro body);
 * - other symbols: global, case-sensitive. Definitions in the same file win; otherwise the files
 *   assembled together with this one are searched (see [DasmIncludeGraph.assembly]);
 * - macro names: like global symbols, but case-insensitive.
 */
object DasmResolver {
    fun resolveSymbol(ref: PsiElement): List<DasmLabelDef> {
        val file = ref.containingFile as? DasmFile ?: return emptyList()
        val name = ref.text
        return when {
            DasmNames.isSpecial(name) -> emptyList()
            DasmNames.isGlobal(name) -> global(file, name) { it.labels }
            else -> sameScope(file, name, ref)
        }
    }

    fun resolveMacro(ref: PsiElement): List<DasmMacroName> {
        val file = ref.containingFile as? DasmFile ?: return emptyList()
        return global(file, DasmNames.macroCallKey(ref.text)) { it.macros }
    }

    /**
     * All definitions of the same symbol as [def] (itself included), e.g. every `xx SET …` line.
     * Used by rename, so they are all renamed together.
     */
    fun sameSymbolDefinitions(def: DasmLabelDef): List<DasmLabelDef> {
        val file = def.containingFile as? DasmFile ?: return listOf(def)
        val name = def.name ?: return listOf(def)
        if (!DasmNames.isGlobal(name)) return sameScope(file, name, def)
        return DasmFileIndex.of(file).labels[name].orEmpty() + otherFiles(file).flatMap { it.labels[name].orEmpty() }
    }

    /**
     * The symbols a reference at [at] can see, one definition per name (for completion): globals of this file and
     * of the files assembled with it (this file's definitions first), `.locals` of the same SUBROUTINE and `name$`
     * labels of the same scope.
     */
    fun visibleSymbols(at: PsiElement): List<DasmLabelDef> {
        val file = at.containingFile as? DasmFile ?: return emptyList()
        val index = DasmFileIndex.of(file)
        val result = linkedMapOf<String, DasmLabelDef>()
        for ((name, defs) in index.labels) {
            val def = if (DasmNames.isGlobal(name)) defs.first() else sameScope(file, name, at).firstOrNull()
            if (def != null) result[name] = def
        }
        for (other in otherFiles(file)) {
            for ((name, defs) in other.labels) if (DasmNames.isGlobal(name)) result.putIfAbsent(name, defs.first())
        }
        return result.values.toList()
    }

    /** The macros callable from [file], one definition per name (this file's first). */
    fun visibleMacros(file: DasmFile): List<DasmMacroName> {
        val result = linkedMapOf<String, DasmMacroName>()
        for (index in listOf(DasmFileIndex.of(file)) + otherFiles(file)) {
            for ((key, defs) in index.macros) result.putIfAbsent(key, defs.first())
        }
        return result.values.toList()
    }

    private fun sameScope(file: DasmFile, name: String, at: PsiElement): List<DasmLabelDef> {
        val index = DasmFileIndex.of(file)
        val scopeOf: (PsiElement) -> DasmFileIndex.Scope = { e ->
            val macro = DasmFileIndex.enclosingMacro(e)
            val offset = e.textRange.startOffset
            if (DasmNames.isLocal(name)) index.localScope(macro, offset) else index.dollarScope(macro, offset)
        }
        val scope = scopeOf(at)
        return index.labels[name].orEmpty().filter { scopeOf(it) == scope }
    }

    private fun <T> global(file: DasmFile, key: String, table: (DasmFileIndex) -> Map<String, List<T>>): List<T> {
        table(DasmFileIndex.of(file))[key]?.let { if (it.isNotEmpty()) return it }
        return otherFiles(file).flatMap { table(it)[key].orEmpty() }
    }

    /** The other files assembled together with [file]. */
    fun assemblyFiles(file: DasmFile): List<DasmFile> {
        val vf = file.originalFile.virtualFile ?: return emptyList()
        val psiManager = PsiManager.getInstance(file.project)
        return DasmIncludeGraph.of(file).assembly(vf).mapNotNull { psiManager.findFile(it) as? DasmFile }
    }

    /** Indexes of the files assembled together with [file]. */
    private fun otherFiles(file: DasmFile): List<DasmFileIndex> = assemblyFiles(file).map { DasmFileIndex.of(it) }
}
