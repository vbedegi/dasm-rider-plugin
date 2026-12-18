package org.dasm.psi

import com.intellij.psi.tree.IElementType
import org.dasm.DasmLanguage

class DasmTokenType(debugName: String) : IElementType(debugName, DasmLanguage)
