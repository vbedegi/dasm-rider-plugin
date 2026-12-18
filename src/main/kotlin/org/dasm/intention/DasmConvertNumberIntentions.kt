package org.dasm.intention

import com.intellij.codeInsight.intention.CustomizableIntentionAction
import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.elementType
import org.dasm.formatter.CaseStyle
import org.dasm.formatter.DasmCodeStyleSettings
import org.dasm.lexer.DasmKeywords
import org.dasm.psi.DasmTypes

/** dasm number literals: `$ff` / `0xff`, `%1010`, `017` (octal), `255`. */
object DasmNumbers {
    enum class Base { HEX, DECIMAL, BINARY, OCTAL }

    fun baseOf(text: String): Base = when {
        text.startsWith("$") || text.startsWith("0x", ignoreCase = true) -> Base.HEX
        text.startsWith("%") -> Base.BINARY
        text.length > 1 && text.startsWith("0") -> Base.OCTAL
        else -> Base.DECIMAL
    }

    fun parse(text: String): Long? = when (baseOf(text)) {
        Base.HEX -> text.removePrefix("$").let { if (it.length > 1 && it[1] in "xX") it.substring(2) else it }.toLongOrNull(16)
        Base.BINARY -> text.substring(1).toLongOrNull(2)
        Base.OCTAL -> text.substring(1).toLongOrNull(8)
        Base.DECIMAL -> text.toLongOrNull()
    }

    /** `$ff` / `$1234` (2 or 4 digits up to $ffff), in [upper] case or not. */
    fun hex(value: Long, upper: Boolean): String {
        val digits = value.toString(16).padStart(if (value <= 0xff) 2 else 4, '0')
        return "$" + if (upper) digits.uppercase() else digits
    }

    /** `%00001010` (8 or 16 digits up to 65535). */
    fun binary(value: Long): String {
        val digits = value.toString(2)
        return "%" + when {
            value <= 0xff -> digits.padStart(8, '0')
            value <= 0xffff -> digits.padStart(16, '0')
            else -> digits
        }
    }
}

/**
 * Alt+Enter on a number: write it in another base, same value (dasm picks zero page / absolute by value, so the
 * binary doesn't change). Not on the raw digits of the HEX directive. No submenu, like the quick fixes.
 */
abstract class DasmConvertNumberIntention(private val target: DasmNumbers.Base, private val label: String) :
    PsiElementBaseIntentionAction(), CustomizableIntentionAction {

    override fun getFamilyName(): String = "Convert number to $label"

    override fun isShowSubmenu(): Boolean = false

    override fun isAvailable(project: Project, editor: Editor?, element: PsiElement): Boolean {
        val number = number(element, editor) ?: return false
        if (DasmNumbers.baseOf(number.text) == target) return false
        val value = DasmNumbers.parse(number.text) ?: return false
        text = "Convert to $label (${format(value, number.containingFile)})"
        return true
    }

    override fun invoke(project: Project, editor: Editor?, element: PsiElement) {
        val number = number(element, editor) ?: return
        val value = DasmNumbers.parse(number.text) ?: return
        val document = editor?.document ?: return
        document.replaceString(number.textRange.startOffset, number.textRange.endOffset, format(value, number.containingFile))
    }

    private fun format(value: Long, file: PsiFile): String = when (target) {
        DasmNumbers.Base.HEX -> DasmNumbers.hex(value, upperHex(file))
        DasmNumbers.Base.BINARY -> DasmNumbers.binary(value)
        else -> value.toString()
    }

    private companion object {
        /** The NUMBER token at the caret or right before it, outside a HEX directive's data. */
        fun number(at: PsiElement, editor: Editor?): PsiElement? {
            val caret = editor?.caretModel?.offset
            val element = if (at.elementType == DasmTypes.NUMBER) at
            else PsiTreeUtil.prevLeaf(at)?.takeIf { it.elementType == DasmTypes.NUMBER && it.textRange.endOffset == caret } ?: return null
            val inHexData = generateSequence(PsiTreeUtil.prevLeaf(element)) { PsiTreeUtil.prevLeaf(it) }
                .takeWhile { '\n' !in it.text }
                .any { it.elementType == DasmTypes.DIRECTIVE && DasmKeywords.isHexDirective(it.text) }
            return if (inHexData) null else element
        }

        /** Hex digit case from the code style; with "keep", the case most hex numbers in the file use. */
        fun upperHex(file: PsiFile): Boolean = when (DasmCodeStyleSettings.optionsFor(file).hexCase) {
            CaseStyle.UPPER -> true
            CaseStyle.LOWER -> false
            CaseStyle.KEEP -> {
                val lettered = PsiTreeUtil.collectElements(file) { it.elementType == DasmTypes.NUMBER && it.text.startsWith("$") }
                    .map { it.text.substring(1) }.filter { s -> s.any { it.isLetter() } }
                lettered.count { it == it.uppercase() } * 2 > lettered.size
            }
        }
    }
}

class DasmToHexIntention : DasmConvertNumberIntention(DasmNumbers.Base.HEX, "hex")

class DasmToDecimalIntention : DasmConvertNumberIntention(DasmNumbers.Base.DECIMAL, "decimal")

class DasmToBinaryIntention : DasmConvertNumberIntention(DasmNumbers.Base.BINARY, "binary")
