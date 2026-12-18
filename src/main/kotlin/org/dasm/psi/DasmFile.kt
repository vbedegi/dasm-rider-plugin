package org.dasm.psi

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import org.dasm.DasmFileType
import org.dasm.DasmLanguage

class DasmFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, DasmLanguage) {
    override fun getFileType(): FileType = DasmFileType

    override fun toString(): String = "dasm File"
}
