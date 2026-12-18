package org.dasm.lexer

import com.intellij.lexer.FlexAdapter

class DasmLexerAdapter : FlexAdapter(_DasmLexer(null))
