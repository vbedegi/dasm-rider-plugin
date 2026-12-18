package org.dasm.psi

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.IncorrectOperationException
import org.dasm.DasmFileType

/** Builds PSI fragments from text, for renames. */
object DasmElementFactory {
    private fun createFile(project: Project, text: String): DasmFile =
        PsiFileFactory.getInstance(project).createFileFromText("dummy.asm", DasmFileType, text) as DasmFile

    private fun <T : PsiElement> create(project: Project, text: String, type: Class<T>, name: String): T =
        PsiTreeUtil.findChildOfType(createFile(project, text), type)?.takeIf { it.text == name }
            ?: throw IncorrectOperationException("'$name' is not a valid dasm name here")

    /** The label token (LABEL / LOCAL_LABEL / DOLLAR_LABEL) for a column-0 definition. */
    fun createLabelToken(project: Project, name: String): PsiElement =
        create(project, "$name\n", DasmLabelDef::class.java, name).firstChild

    fun createSymbolRef(project: Project, name: String): DasmSymbolRef =
        create(project, "\tlda $name\n", DasmSymbolRef::class.java, name)

    fun createMacroNameToken(project: Project, name: String): PsiElement =
        create(project, "\tmac $name\n\tendm\n", DasmMacroName::class.java, name).firstChild

    fun createMacroRef(project: Project, name: String): DasmMacroRef =
        create(project, "\t$name\n", DasmMacroRef::class.java, name)
}
