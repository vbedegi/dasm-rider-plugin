package org.dasm

import com.intellij.lang.Language

object DasmLanguage : Language("dasm") {
    private fun readResolve(): Any = DasmLanguage

    override fun getDisplayName(): String = "dasm"

    override fun isCaseSensitive(): Boolean = true
}
