package org.dasm.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.openapi.project.Project
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import org.dasm.DasmLanguage
import org.dasm.lexer.DasmLexerAdapter
import org.dasm.psi.DasmFile
import org.dasm.psi.DasmTokenSets
import org.dasm.psi.DasmTypes

class DasmParserDefinition : ParserDefinition {
    override fun createLexer(project: Project?): Lexer = DasmLexerAdapter()

    override fun createParser(project: Project?): PsiParser = DasmParser()

    override fun getFileNodeType(): IFileElementType = FILE

    override fun getCommentTokens(): TokenSet = DasmTokenSets.COMMENTS

    override fun getStringLiteralElements(): TokenSet = DasmTokenSets.STRINGS

    override fun createElement(node: ASTNode): PsiElement = DasmTypes.Factory.createElement(node)

    override fun createFile(viewProvider: FileViewProvider): PsiFile = DasmFile(viewProvider)

    companion object {
        @JvmField
        val FILE = IFileElementType(DasmLanguage)
    }
}
