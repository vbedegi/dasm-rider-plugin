package org.dasm

import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

object DasmFileType : LanguageFileType(DasmLanguage) {
    /** Extensions registered in plugin.xml; kept here so tests can check them. */
    val EXTENSIONS = listOf("asm", "inc")

    override fun getName(): String = "dasm"

    override fun getDescription(): String = "dasm 6502 assembly"

    override fun getDefaultExtension(): String = "asm"

    override fun getIcon(): Icon = DasmIcons.FILE
}
