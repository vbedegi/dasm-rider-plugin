package org.dasm.navigation

import com.intellij.navigation.ChooseByNameContributorEx
import com.intellij.navigation.NavigationItem
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FileTypeIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.Processor
import com.intellij.util.indexing.FindSymbolParameters
import com.intellij.util.indexing.IdFilter
import org.dasm.DasmFileType
import org.dasm.psi.DasmFile
import org.dasm.psi.DasmNamedElement
import org.dasm.psi.DasmNames
import org.dasm.resolve.DasmFileIndex

/** Go to Symbol: global labels, constants and macros of every dasm file. */
class DasmChooseByNameContributor : ChooseByNameContributorEx {
    override fun processNames(processor: Processor<in String>, scope: GlobalSearchScope, filter: IdFilter?) {
        forEachFile(scope) { index ->
            for (name in index.labels.keys) if (DasmNames.isGlobal(name) && !processor.process(name)) return@forEachFile false
            for (defs in index.macros.values) for (def in defs) if (!processor.process(def.name ?: continue)) return@forEachFile false
            true
        }
    }

    override fun processElementsWithName(
        name: String,
        processor: Processor<in NavigationItem>,
        parameters: FindSymbolParameters,
    ) {
        forEachFile(parameters.searchScope) { index ->
            val elements: List<DasmNamedElement> =
                (if (DasmNames.isGlobal(name)) index.labels[name].orEmpty() else emptyList()) +
                    index.macros[DasmNames.macroDefinitionKey(name)].orEmpty().filter { it.name == name }
            elements.all { processor.process(it) }
        }
    }

    private fun forEachFile(scope: GlobalSearchScope, action: (DasmFileIndex) -> Boolean) {
        val project = scope.project ?: return
        if (com.intellij.openapi.project.DumbService.isDumb(project)) return
        val psiManager = PsiManager.getInstance(project)
        for (vf in FileTypeIndex.getFiles(DasmFileType, scope)) {
            val file = psiManager.findFile(vf) as? DasmFile ?: continue
            if (!action(DasmFileIndex.of(file))) return
        }
    }
}
