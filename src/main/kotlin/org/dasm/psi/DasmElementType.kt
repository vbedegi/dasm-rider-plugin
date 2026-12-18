package org.dasm.psi

import com.intellij.psi.tree.IElementType
import org.dasm.DasmLanguage

class DasmElementType(debugName: String) : IElementType(debugName, DasmLanguage)
