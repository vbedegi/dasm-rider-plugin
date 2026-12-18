package org.dasm.navigation

import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.psi.PsiReference
import com.intellij.psi.search.UsageSearchContext
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.util.Processor
import org.dasm.psi.DasmMacroName

/**
 * Macro names are case-insensitive, but the platform's word search for references is case-sensitive.
 * This adds a case-insensitive search, so `MAC Wait` finds `wait` and `.WAIT.w` calls too.
 */
class DasmMacroReferencesSearcher : QueryExecutorBase<PsiReference, ReferencesSearch.SearchParameters>(true) {
    override fun processQuery(parameters: ReferencesSearch.SearchParameters, consumer: Processor<in PsiReference>) {
        val macro = parameters.elementToSearch as? DasmMacroName ?: return
        val name = macro.name ?: return
        parameters.optimizer.searchWord(name, parameters.effectiveSearchScope, UsageSearchContext.IN_CODE, false, macro)
    }
}
