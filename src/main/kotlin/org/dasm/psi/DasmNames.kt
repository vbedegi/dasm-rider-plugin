package org.dasm.psi

import com.intellij.icons.AllIcons
import com.intellij.psi.util.PsiTreeUtil
import org.dasm.lexer.DasmLexerAdapter
import javax.swing.Icon

/** dasm symbol naming rules (checked against dasm's src/symbols.c and src/main.c). */
object DasmNames {
    /** `.name`: scoped by SUBROUTINE (and by each macro). `.`, `..`, `...` are special symbols, not locals. */
    fun isLocal(name: String): Boolean = name.length > 1 && name[0] == '.' && name != ".." && name != "..."

    /** `name$`: scoped between two non-local labels. */
    fun isDollar(name: String): Boolean = name.length > 1 && name.endsWith("$")

    fun isGlobal(name: String): Boolean = !isLocal(name) && !isDollar(name) && !isSpecial(name)

    /** `.` (current PC), `..`, `...`: never resolved. */
    fun isSpecial(name: String): Boolean = name == "." || name == ".." || name == "..."

    enum class Kind { GLOBAL, LOCAL, DOLLAR }

    fun kind(name: String): Kind = when {
        isLocal(name) -> Kind.LOCAL
        isDollar(name) -> Kind.DOLLAR
        else -> Kind.GLOBAL
    }

    /** Macro names are case-insensitive in dasm (v_macro lowercases the name). */
    fun macroDefinitionKey(name: String): String = name.lowercase()

    /** A macro call is looked up like a mnemonic: lowercased, leading "." and ".ext" suffix dropped. */
    fun macroCallKey(text: String): String = text.lowercase().removePrefix(".").substringBefore('.')

    /** True if [name] is exactly one label token when written at column 0 (`foo`, `.loop`, `1$`). */
    fun isValidName(name: String): Boolean {
        if (name.isEmpty()) return false
        val lexer = DasmLexerAdapter()
        lexer.start(name)
        val type = lexer.tokenType
        if (type != DasmTypes.LABEL && type != DasmTypes.LOCAL_LABEL && type != DasmTypes.DOLLAR_LABEL) return false
        if (lexer.tokenEnd != name.length) return false
        return name.none { it == '{' || it == '}' }
    }
}

enum class DasmLabelKind(val description: String, val icon: Icon) {
    LABEL("label", AllIcons.Nodes.Function),
    SUBROUTINE("subroutine", AllIcons.Nodes.Method),
    CONSTANT("constant", AllIcons.Nodes.Constant),
    LOCAL_LABEL("local label", AllIcons.Nodes.Variable),
    ;

    companion object {
        fun of(def: DasmLabelDef): DasmLabelKind {
            val name = def.name ?: return LABEL
            if (!DasmNames.isGlobal(name)) return LOCAL_LABEL
            return when (PsiTreeUtil.skipWhitespacesAndCommentsForward(def)) {
                is DasmAssignment -> CONSTANT
                is DasmSubroutineDirective -> SUBROUTINE
                else -> LABEL
            }
        }
    }
}
