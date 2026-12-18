package org.dasm.completion

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.icons.AllIcons
import com.intellij.openapi.util.text.StringUtil
import com.intellij.patterns.PlatformPatterns.psiElement
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.ProcessingContext
import org.dasm.lexer.DasmKeywords
import org.dasm.psi.DasmAssignment
import org.dasm.psi.DasmFile
import org.dasm.inspection.DasmUnresolvedSymbolInspection
import org.dasm.psi.DasmInstruction
import org.dasm.psi.DasmLabelDef
import org.dasm.psi.DasmLabelKind
import org.dasm.psi.DasmMacroRef
import org.dasm.psi.DasmNames
import org.dasm.psi.DasmOperands
import org.dasm.psi.DasmSymbolRef
import org.dasm.psi.DasmTypes
import org.dasm.resolve.DasmFileIndex
import org.dasm.resolve.DasmResolver

/**
 * Completion: symbols in operands, mnemonics / directives / macros at the start of a statement, and at column 0
 * the names of undefined symbols that a label there would define.
 * What is offered follows dasm's scoping, as resolution does ([DasmResolver]).
 */
class DasmCompletionContributor : CompletionContributor() {
    init {
        extend(CompletionType.BASIC, psiElement().withParent(DasmSymbolRef::class.java), SymbolProvider)
        extend(CompletionType.BASIC, psiElement().withParent(DasmMacroRef::class.java), StatementProvider)
        extend(CompletionType.BASIC, psiElement().withParent(DasmLabelDef::class.java), LabelProvider)
    }

    /**
     * At column 0: names used but not defined (as reported by [DasmUnresolvedSymbolInspection]) that a label here
     * would define. Global names used in this file or the files assembled with it; `.local` names used in the same
     * SUBROUTINE block; `name$` names used in the same scope.
     */
    private object LabelProvider : CompletionProvider<CompletionParameters>() {
        override fun addCompletions(parameters: CompletionParameters, context: ProcessingContext, result: CompletionResultSet) {
            val def = parameters.position.parent as? DasmLabelDef ?: return
            val file = def.containingFile as? DasmFile ?: return
            val set = result.withPrefixMatcher(typedPrefix(parameters))
            val index = DasmFileIndex.of(file)
            val macro = DasmFileIndex.enclosingMacro(def)
            val start = def.textRange.startOffset
            val localScope = index.localScope(macro, start)
            // The label being typed starts a `name$` scope of its own: a `name$` label here belongs to the scope
            // before it, as do the uses that only the typed label separates from it.
            val dollarScope = index.dollarScope(macro, start - 1)
            fun fits(ref: DasmSymbolRef): Boolean {
                val refMacro = DasmFileIndex.enclosingMacro(ref)
                val offset = ref.textRange.startOffset
                return when (DasmNames.kind(ref.text)) {
                    DasmNames.Kind.GLOBAL -> true
                    DasmNames.Kind.LOCAL -> index.localScope(refMacro, offset) == localScope
                    DasmNames.Kind.DOLLAR -> index.dollarScope(refMacro, offset).let { it == dollarScope || it.macro == macro && it.start == start }
                }
            }

            val offered = mutableSetOf<String>()
            fun offer(ref: DasmSymbolRef, where: String) {
                val name = ref.text
                if (!DasmNames.isValidName(name) || !offered.add(name)) return
                set.addElement(LookupElementBuilder.create(name).withTypeText("undefined, used in $where"))
            }
            fun line(ref: DasmSymbolRef) = StringUtil.offsetToLineNumber(ref.containingFile.text, ref.textOffset) + 1

            for (ref in PsiTreeUtil.findChildrenOfType(file, DasmSymbolRef::class.java)) {
                if (fits(ref) && DasmUnresolvedSymbolInspection.isUnresolved(ref)) offer(ref, "line ${line(ref)}")
            }
            for (other in DasmResolver.assemblyFiles(file)) {
                for (ref in PsiTreeUtil.findChildrenOfType(other, DasmSymbolRef::class.java)) {
                    if (DasmNames.isGlobal(ref.text) && DasmUnresolvedSymbolInspection.isUnresolved(ref)) offer(ref, "${other.name}:${line(ref)}")
                }
            }
        }
    }

    /** Labels and constants visible at the operand. */
    private object SymbolProvider : CompletionProvider<CompletionParameters>() {
        override fun addCompletions(parameters: CompletionParameters, context: ProcessingContext, result: CompletionResultSet) {
            val ref = parameters.position.parent
            if (continuesNumber(ref) || isIndexRegister(ref)) return
            val here = parameters.originalFile
            val set = result.withPrefixMatcher(typedPrefix(parameters))
            for (def in DasmResolver.visibleSymbols(ref)) {
                val name = def.name ?: continue
                val kind = DasmLabelKind.of(def)
                val value = (PsiTreeUtil.skipWhitespacesAndCommentsForward(def) as? DasmAssignment)
                    ?.text?.replace(Regex("\\s+"), " ")?.trim()
                val file = def.containingFile.originalFile
                set.addElement(
                    LookupElementBuilder.create(def, name)
                        .withIcon(kind.icon)
                        .withTailText(value?.let { " $it" }, true)
                        .withTypeText(if (file != here) file.name else kind.description),
                )
            }
        }
    }

    /** Mnemonics, directives and macros where a statement starts. */
    private object StatementProvider : CompletionProvider<CompletionParameters>() {
        private val directives = DasmKeywords.DIRECTIVES + listOf("dc.b", "dc.w", "ds.b", "ds.w")

        override fun addCompletions(parameters: CompletionParameters, context: ProcessingContext, result: CompletionResultSet) {
            val prefix = typedPrefix(parameters)
            val upper = prefix.any { it.isLetter() } && prefix == prefix.uppercase()
            val set = result.withPrefixMatcher(prefix).caseInsensitive()
            fun case(word: String) = if (upper) word.uppercase() else word
            for (m in DasmKeywords.MNEMONICS) {
                set.addElement(LookupElementBuilder.create(case(m)).bold().withTypeText("instruction"))
            }
            for (d in directives) {
                set.addElement(LookupElementBuilder.create(case(d)).withTypeText("directive"))
            }
            val file = parameters.position.containingFile as? DasmFile ?: return
            val here = parameters.originalFile
            for (macro in DasmResolver.visibleMacros(file)) {
                val name = macro.name ?: continue
                val macroFile = macro.containingFile.originalFile
                set.addElement(
                    LookupElementBuilder.create(macro, name)
                        .withIcon(AllIcons.Nodes.Template)
                        .withTypeText(if (macroFile != here) "macro, ${macroFile.name}" else "macro"),
                )
            }
        }
    }

    private companion object {
        /** Number starts the caret may be glued to: "$" and "%" alone are not NUMBER tokens yet. */
        private val NUMBER_STARTS = setOf("$", "%")

        /** The caret directly follows a number, a character literal or "$" / "%" ("#0", "$", "$12"): no symbol can follow. */
        fun continuesNumber(ref: PsiElement): Boolean {
            val prev = PsiTreeUtil.prevLeaf(ref) ?: return false
            if (prev.textRange.endOffset != ref.textRange.startOffset) return false
            val type = prev.node.elementType
            return type == DasmTypes.NUMBER || type == DasmTypes.CHAR || prev.text in NUMBER_STARTS
        }

        /** After a comma in an instruction's operands only an index register (X / Y) can follow. */
        fun isIndexRegister(ref: PsiElement): Boolean {
            val operands = ref.parent as? DasmOperands ?: return false
            if (operands.parent !is DasmInstruction) return false
            return generateSequence(ref.prevSibling) { it.prevSibling }.any { it.node.elementType == DasmTypes.COMMA }
        }

        /** What was typed of the name before the caret, including a leading "." of a local label. */
        fun typedPrefix(parameters: CompletionParameters): String {
            val element = parameters.position
            val end = parameters.offset - element.textRange.startOffset
            return element.text.substring(0, end.coerceIn(0, element.textLength))
        }
    }
}
