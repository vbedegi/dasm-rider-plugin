package org.dasm.psi

import com.intellij.psi.tree.TokenSet

object DasmTokenSets {
    @JvmField
    val COMMENTS: TokenSet = TokenSet.create(DasmTypes.COMMENT)

    @JvmField
    val STRINGS: TokenSet = TokenSet.create(DasmTypes.STRING)
}
