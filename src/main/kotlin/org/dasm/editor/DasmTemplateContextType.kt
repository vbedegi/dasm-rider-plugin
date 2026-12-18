package org.dasm.editor

import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.TemplateContextType
import com.intellij.psi.PsiComment
import com.intellij.psi.util.elementType
import org.dasm.psi.DasmFile
import org.dasm.psi.DasmTypes

/** Live templates (`mac`, `if`, `ife`, `rep`, `sub`) in dasm files, outside comments and strings. */
// Block templates are typed on an indented line: the platform indents their following lines like it.
class DasmTemplateContextType : TemplateContextType("dasm") {
    override fun isInContext(context: TemplateActionContext): Boolean {
        val file = context.file as? DasmFile ?: return false
        val element = file.findElementAt((context.startOffset - 1).coerceAtLeast(0)) ?: return true
        return element !is PsiComment && element.elementType != DasmTypes.STRING
    }
}
