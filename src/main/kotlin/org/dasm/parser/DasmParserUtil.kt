package org.dasm.parser

import com.intellij.lang.PsiBuilder
import com.intellij.lang.parser.GeneratedParserUtilBase
import org.dasm.psi.DasmTypes

/** External rules used by Dasm.bnf. */
class DasmParserUtil : GeneratedParserUtilBase() {
    companion object {
        /** Directives that open or close a block; never parsed as a plain directive statement. */
        private val BLOCK_DIRECTIVES = setOf(
            "mac", "macro", "endm",
            "if", "ifconst", "ifnconst", "ifndef", "else", "endif", "eif",
            "repeat", "repend",
        )

        private fun directiveName(b: PsiBuilder): String? =
            if (b.tokenType == DasmTypes.DIRECTIVE) b.tokenText?.lowercase()?.removePrefix(".") else null

        /**
         * Consumes a DIRECTIVE token whose name is one of [names]: case-insensitive, leading "." ignored,
         * and a ".ext" suffix allowed (`seg.u` matches "seg").
         */
        @JvmStatic
        fun directive(b: PsiBuilder, level: Int, vararg names: String): Boolean {
            val name = directiveName(b) ?: return false
            if (name !in names && name.substringBefore('.') !in names) return false
            b.advanceLexer()
            return true
        }

        /** True (without consuming) if the current token is a block directive. */
        @JvmStatic
        fun blockDirective(b: PsiBuilder, level: Int): Boolean = directiveName(b) in BLOCK_DIRECTIVES
    }
}
