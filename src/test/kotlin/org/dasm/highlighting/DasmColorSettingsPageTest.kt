package org.dasm.highlighting

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class DasmColorSettingsPageTest : BasePlatformTestCase() {
    /** Every colour listed on the settings page must appear somewhere in the demo text. */
    fun testDemoTextShowsEveryCategory() {
        val page = DasmColorSettingsPage()
        val highlighter = page.highlighter
        val lexer = highlighter.highlightingLexer
        lexer.start(page.demoText)
        val shown = mutableSetOf<Any>()
        while (lexer.tokenType != null) {
            shown.addAll(highlighter.getTokenHighlights(lexer.tokenType!!))
            lexer.advance()
        }
        val missing = page.attributeDescriptors.filter { it.key !in shown }.map { it.displayName }
        assertEmpty("not shown in demo text: $missing", missing)
    }

    /** (token text, its colour key) for every token of [text], whitespace left out. */
    private fun colours(text: String): List<Pair<String, TextAttributesKey?>> {
        val highlighter = DasmSyntaxHighlighter()
        val lexer = highlighter.highlightingLexer
        lexer.start(text)
        val out = mutableListOf<Pair<String, TextAttributesKey?>>()
        while (lexer.tokenType != null) {
            val token = text.substring(lexer.tokenStart, lexer.tokenEnd)
            if (token.isNotBlank()) out += token to highlighter.getTokenHighlights(lexer.tokenType!!).firstOrNull()
            lexer.advance()
        }
        return out
    }

    fun testLocalLabelsAreColouredLikeGlobalOnes() {
        val c = colours(DasmColorSettingsPage.DEMO_TEXT)
        assertTrue(("start:" to DasmSyntaxHighlighter.LABEL) in c || ("start" to DasmSyntaxHighlighter.LABEL) in c)
        assertTrue(("message" to DasmSyntaxHighlighter.IDENTIFIER) in c)
        assertTrue((".loop" to DasmSyntaxHighlighter.LOCAL_LABEL) in c)
        assertTrue((".loop" to DasmSyntaxHighlighter.LOCAL_LABEL_REFERENCE) in c)
        assertTrue(("1$" to DasmSyntaxHighlighter.LOCAL_LABEL) in c)
        assertTrue(("1$" to DasmSyntaxHighlighter.LOCAL_LABEL_REFERENCE) in c)
        // Defaults fall back to the global label / identifier colours.
        assertEquals(DasmSyntaxHighlighter.LABEL, DasmSyntaxHighlighter.LOCAL_LABEL.fallbackAttributeKey)
        assertEquals(DasmSyntaxHighlighter.IDENTIFIER, DasmSyntaxHighlighter.LOCAL_LABEL_REFERENCE.fallbackAttributeKey)
    }

    fun testDefinitionOnlyAtColumnZero() {
        val c = colours(".a\tnop\r\n\tbne .a\n")
        assertEquals(listOf(DasmSyntaxHighlighter.LOCAL_LABEL, DasmSyntaxHighlighter.LOCAL_LABEL_REFERENCE),
            c.filter { it.first == ".a" }.map { it.second })
    }
}
