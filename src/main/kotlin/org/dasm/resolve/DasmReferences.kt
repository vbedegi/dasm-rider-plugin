package org.dasm.resolve

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.PsiReferenceBase
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.resolve.ResolveCache
import org.dasm.psi.DasmElementFactory
import org.dasm.psi.DasmIncdirDirective
import org.dasm.psi.impl.DasmFilePathMixin

/**
 * Base for symbol and macro references. A name can have several definitions (SET redefinitions,
 * duplicate labels); [resolve] then returns the first one, [multiResolve] all of them.
 */
abstract class DasmPolyReference(element: PsiElement) :
    PsiPolyVariantReferenceBase<PsiElement>(element, TextRange(0, element.textLength), false) {

    protected abstract fun targets(): List<PsiElement>

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> =
        ResolveCache.getInstance(element.project).resolveWithCaching(this, RESOLVER, false, incompleteCode)

    override fun resolve(): PsiElement? = multiResolve(false).firstOrNull()?.element

    override fun getVariants(): Array<Any> = emptyArray()

    private companion object {
        val RESOLVER = ResolveCache.PolyVariantResolver<DasmPolyReference> { ref, _ ->
            ref.targets().map { PsiElementResolveResult(it) }.toTypedArray()
        }
    }
}

class DasmSymbolReference(element: PsiElement) : DasmPolyReference(element) {
    override fun targets(): List<PsiElement> = DasmResolver.resolveSymbol(element)

    override fun handleElementRename(newElementName: String): PsiElement =
        element.replace(DasmElementFactory.createSymbolRef(element.project, newElementName))
}

class DasmMacroReference(element: PsiElement) : DasmPolyReference(element) {
    override fun targets(): List<PsiElement> = DasmResolver.resolveMacro(element)

    override fun handleElementRename(newElementName: String): PsiElement =
        element.replace(DasmElementFactory.createMacroRef(element.project, newElementName))
}

/** Path in INCLUDE / INCBIN (a file) or INCDIR (a directory). Soft: a missing file is not an error. */
class DasmFileReference(element: DasmFilePathMixin) :
    PsiReferenceBase<DasmFilePathMixin>(element, pathRange(element), true) {

    override fun resolve(): PsiElement? {
        val file = element.containingFile.originalFile
        val vf = file.virtualFile ?: return null
        val directory = element.parent is DasmIncdirDirective
        val target = DasmIncludeGraph.of(file).resolve(vf, element.path, directory) ?: return null
        val psiManager = PsiManager.getInstance(element.project)
        return if (target.isDirectory) psiManager.findDirectory(target) else psiManager.findFile(target)
    }

    override fun getVariants(): Array<Any> = emptyArray()

    private companion object {
        /** Inside the quotes (an unterminated string has no closing quote), or the whole unquoted path. */
        fun pathRange(element: PsiElement): TextRange {
            val text = element.text
            if (!text.startsWith("\"")) return TextRange(0, text.length)
            val end = if (text.length > 1 && text.endsWith("\"")) text.length - 1 else text.length
            return TextRange(1, maxOf(1, end))
        }
    }
}
