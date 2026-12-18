package org.dasm.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.elementType
import org.dasm.psi.DasmAssignment
import org.dasm.psi.DasmElseBranch
import org.dasm.psi.DasmFile
import org.dasm.psi.DasmIfBlock
import org.dasm.psi.DasmLabelDef
import org.dasm.psi.DasmMacroDef
import org.dasm.psi.DasmMacroRef
import org.dasm.psi.DasmNames
import org.dasm.psi.DasmOperands
import org.dasm.psi.DasmPlainDirective
import org.dasm.psi.DasmRepeatBlock
import org.dasm.psi.DasmSymbolRef
import org.dasm.psi.DasmTypes
import org.dasm.resolve.DasmIncludeGraph
import org.dasm.resolve.DasmResolver

/*
 * Simple warnings. Each is an inspection, so it can be turned off or given another severity in
 * Settings → Editor → Inspections → dasm. They skip what dasm allows but resolution can't follow, to avoid false
 * alarms.
 */

/** A symbol that resolves to no definition; fixes change it to a similar visible name or create the label. */
class DasmUnresolvedSymbolInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = object : PsiElementVisitor() {
        override fun visitElement(element: PsiElement) {
            if (element !is DasmSymbolRef || !isUnresolved(element)) return
            val name = element.text
            val fixes = DasmSimilarNames.forSymbol(element).map { DasmChangeToFix(element, it) } +
                listOfNotNull(if (DasmNames.isValidName(name)) DasmCreateLabelFix(element) else null)
            holder.registerProblem(element, "Unresolved symbol '$name'", ProblemHighlightType.LIKE_UNKNOWN_SYMBOL, *fixes.toTypedArray<com.intellij.codeInspection.LocalQuickFix>())
        }
    }

    companion object {
        /**
         * A reference the inspection reports: resolves to nothing, and isn't one of the cases dasm allows but
         * resolution can't follow. Also used by completion of label names at column 0.
         */
        fun isUnresolved(ref: DasmSymbolRef): Boolean {
            val name = ref.text
            if (name.lowercase() in REGISTERS || DasmNames.isSpecial(name)) return false
            if (testsExistence(ref) || touchesMacroArgument(ref)) return false
            if (DasmNames.isGlobal(name) && DasmFiles.looksLikeLibrary(ref.containingFile)) return false
            val reference = ref.reference as? PsiPolyVariantReference ?: return false
            return reference.multiResolve(false).isEmpty()
        }

        /** Register operands: `asl a`, `lda foo,x`, `lda (ptr),y`. */
        private val REGISTERS = setOf("a", "x", "y")

        /** An operand of IFCONST / IFNCONST / IFNDEF: it asks whether the symbol exists. */
        private fun testsExistence(ref: DasmSymbolRef): Boolean {
            val block = (ref.parent as? DasmOperands)?.parent as? DasmIfBlock ?: return false
            val directive = block.node.findChildByType(DasmTypes.DIRECTIVE)?.text?.lowercase()?.removePrefix(".")
            return directive == "ifconst" || directive == "ifnconst" || directive == "ifndef"
        }

        /** Part of a name built with a macro argument (`foo{1}`, `{1}bar`). */
        private fun touchesMacroArgument(ref: DasmSymbolRef): Boolean =
            PsiTreeUtil.nextLeaf(ref).elementType == DasmTypes.MACRO_ARG || PsiTreeUtil.prevLeaf(ref).elementType == DasmTypes.MACRO_ARG
    }
}

/** A statement word that is neither a mnemonic, a directive nor a known macro; fixes suggest similar ones. */
class DasmUnknownInstructionInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = object : PsiElementVisitor() {
        override fun visitElement(element: PsiElement) {
            if (element !is DasmMacroRef) return
            val file = element.containingFile
            if (DasmFiles.looksLikeLibrary(file) || DasmFiles.usesOtherProcessor(file)) return
            val reference = element.reference as? PsiPolyVariantReference ?: return
            if (reference.multiResolve(false).isNotEmpty()) return
            val fixes = DasmSimilarNames.forInstruction(element).map { DasmChangeToFix(element, it) }
            holder.registerProblem(element, "Unknown instruction or macro '${element.text}'", ProblemHighlightType.LIKE_UNKNOWN_SYMBOL, *fixes.toTypedArray<com.intellij.codeInspection.LocalQuickFix>())
        }
    }
}

/** An address label defined more than once in the same scope. */
class DasmDuplicateLabelInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = object : PsiElementVisitor() {
        override fun visitElement(element: PsiElement) {
            if (element !is DasmLabelDef || !counts(element)) return
            val name = element.name ?: return
            val other = DasmResolver.sameSymbolDefinitions(element).firstOrNull { it != element && counts(it) } ?: return
            holder.registerProblem(element, "Label '$name' is also defined at ${where(other)}")
        }
    }

    private companion object {
        /**
         * An address label outside conditional, macro and REPEAT bodies: `=`/EQU/SET lines may be redefined, IF/ELSE
         * branches can define the same label each, and bodies are assembled any number of times.
         */
        fun counts(def: DasmLabelDef): Boolean =
            PsiTreeUtil.skipWhitespacesAndCommentsForward(def) !is DasmAssignment &&
                PsiTreeUtil.getParentOfType(def, DasmIfBlock::class.java, DasmElseBranch::class.java, DasmMacroDef::class.java, DasmRepeatBlock::class.java) == null

        fun where(def: DasmLabelDef): String {
            val file = def.containingFile
            return "${file.name}:${StringUtil.offsetToLineNumber(file.text, def.textOffset) + 1}"
        }
    }
}

/** Facts about a file the inspections share. */
internal object DasmFiles {
    private val SUPPORTED_PROCESSORS = setOf("6502", "65c02")

    /**
     * Included by no file and without PROCESSOR: an include file opened on its own. Its global symbols and macros
     * usually come from the program that includes it, which the IDE doesn't know.
     */
    fun looksLikeLibrary(file: PsiFile): Boolean {
        val vf = file.originalFile.virtualFile ?: return false
        if (DasmIncludeGraph.of(file).ancestors(vf).isNotEmpty()) return false
        return processors(file).isEmpty()
    }

    /** A PROCESSOR other than 6502 / 65C02 in this file or the files assembled with it (other mnemonics). */
    fun usesOtherProcessor(file: PsiFile): Boolean {
        val dasmFile = file as? DasmFile ?: return false
        return (listOf(dasmFile) + DasmResolver.assemblyFiles(dasmFile)).any { f ->
            processors(f).any { it.lowercase() !in SUPPORTED_PROCESSORS }
        }
    }

    /** A PROCESSOR other than 6502 (65C02 timings differ) in this file or the files assembled with it. */
    fun usesProcessorOtherThan6502(file: PsiFile): Boolean {
        val dasmFile = file as? DasmFile ?: return false
        return (listOf(dasmFile) + DasmResolver.assemblyFiles(dasmFile)).any { f -> processors(f).any { it.lowercase() != "6502" } }
    }

    /** The PROCESSOR values in [file]. */
    private fun processors(file: PsiFile): List<String> = CachedValuesManager.getCachedValue(file) {
        val values = PsiTreeUtil.findChildrenOfType(file, DasmPlainDirective::class.java).mapNotNull { d ->
            val words = d.text.trim().split(Regex("\\s+"))
            if (words.size >= 2 && words[0].lowercase().removePrefix(".") == "processor") words[1] else null
        }
        CachedValueProvider.Result.create(values, file)
    }
}
