package org.dasm.formatter

import com.intellij.openapi.util.TextRange
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.dasm.lexer.DasmLexerAdapter
import org.dasm.psi.DasmTypes

enum class CaseStyle { KEEP, LOWER, UPPER }

data class DasmFormatOptions(
    /** Column of mnemonics and directives (0-based, tab stops every [tabSize]). */
    val mnemonicColumn: Int = 16,
    val useTabs: Boolean = true,
    val tabSize: Int = 8,
    /** Extra indent per nesting level inside MAC / IF / REPEAT bodies. */
    val nestedIndent: Int = 2,
    val mnemonicCase: CaseStyle = CaseStyle.KEEP,
    val hexCase: CaseStyle = CaseStyle.KEEP,
    /**
     * When a label reaches the mnemonic column, move an instruction or macro call after it to the next line.
     * Directives (constants, data, SUBROUTINE, blocks) always stay on the label's line.
     */
    val splitLongLabels: Boolean = true,
)

/**
 * Line-based dasm formatter. Text in, text out; uses only the lexer.
 *
 * Invariant: a line that starts in column 0 still does, an indented line stays indented (in dasm that is
 * the difference between a label and an instruction).
 *
 * Per line:
 * - label in column 0 stays there; the statement after it moves to the mnemonic column (+ nesting);
 * - an indented statement moves to the mnemonic column (+ nesting);
 * - `name = value` lines keep their spacing (aligned `=` stay aligned);
 * - one space between mnemonic/directive and operands; operand text itself is kept;
 * - a trailing comment keeps its original gap; full-line comments are left alone;
 * - lines touched by a multi-line block comment are left alone;
 * - trailing whitespace is removed; empty lines stay empty;
 * - an instruction or macro call after a label that reaches the mnemonic column moves to its own line
 *   ([DasmFormatOptions.splitLongLabels]); the label keeps its address, so the binary is unchanged.
 *
 * The only change to the line count is that split; everything else is line for line.
 * Expects "\n" line separators (as in IntelliJ documents).
 */
object DasmLineFormatter {
    private data class Token(val type: IElementType, val text: String)

    private val LABEL_TYPES = setOf(DasmTypes.LABEL, DasmTypes.LOCAL_LABEL, DasmTypes.DOLLAR_LABEL, DasmTypes.IDENTIFIER)
    private val WORD_TYPES = setOf(DasmTypes.MNEMONIC, DasmTypes.DIRECTIVE, DasmTypes.IDENTIFIER)
    private val OPENERS = setOf("mac", "macro", "if", "ifconst", "ifnconst", "ifndef", "repeat")
    private val MIDDLES = setOf("else")
    private val CLOSERS = setOf("endm", "endif", "eif", "repend")

    /** Formats [text]; only lines intersecting one of [ranges] are changed (all lines if null). */
    fun format(text: String, options: DasmFormatOptions, ranges: List<TextRange>? = null): String {
        val lines = text.split('\n')
        val lineStarts = IntArray(lines.size)
        for (i in 1 until lines.size) lineStarts[i] = lineStarts[i - 1] + lines[i - 1].length + 1

        val tokensByLine = Array(lines.size) { mutableListOf<Token>() }
        val frozen = BooleanArray(lines.size)
        val lexer = DasmLexerAdapter()
        lexer.start(text)
        var line = 0
        while (lexer.tokenType != null) {
            val type = lexer.tokenType!!
            val start = lexer.tokenStart
            val end = lexer.tokenEnd
            while (line + 1 < lines.size && lineStarts[line + 1] <= start) line++
            if (type == DasmTypes.EOL) {
                lexer.advance(); continue
            }
            val tokenText = text.substring(start, end)
            if (type == DasmTypes.COMMENT && tokenText.contains('\n')) {
                val lastLine = line + tokenText.count { it == '\n' }
                for (l in line..lastLine.coerceAtMost(lines.size - 1)) frozen[l] = true
            }
            tokensByLine[line] += Token(type, tokenText)
            lexer.advance()
        }

        val out = StringBuilder(text.length + 64)
        var depth = 0
        for (i in lines.indices) {
            val tokens = tokensByLine[i]
            val keyword = blockKeyword(tokens)
            val lineDepth = when (keyword) {
                in MIDDLES, in CLOSERS -> (depth - 1).coerceAtLeast(0)
                else -> depth
            }
            when (keyword) {
                in OPENERS -> depth++
                in CLOSERS -> depth = (depth - 1).coerceAtLeast(0)
            }

            val inRange = ranges == null || ranges.any { intersects(it, lineStarts[i], lineStarts[i] + lines[i].length) }
            out.append(if (inRange && !frozen[i]) formatLine(lines[i], tokens, lineDepth, options) else lines[i])
            if (i < lines.size - 1) out.append('\n')
        }
        return out.toString()
    }

    private fun intersects(range: TextRange, lineStart: Int, lineEnd: Int): Boolean =
        range.startOffset <= lineEnd && range.endOffset >= lineStart

    /** Lowercased block directive (MAC, IF…, ELSE, END…, REPEAT/REPEND) in statement position, if any. */
    private fun blockKeyword(tokens: List<Token>): String? {
        val word = statementStart(tokens)?.let { tokens[it] } ?: return null
        if (word.type != DasmTypes.DIRECTIVE) return null
        return word.text.lowercase().removePrefix(".").substringBefore('.')
    }

    /** Index of the first statement token (after an optional column-0 label and colon), or null. */
    private fun statementStart(tokens: List<Token>): Int? {
        var i = 0
        if (tokens.isEmpty()) return null
        if (tokens[0].type in LABEL_TYPES) {
            i++
            if (i < tokens.size && tokens[i].type == DasmTypes.COLON) i++
        }
        while (i < tokens.size && tokens[i].type == TokenType.WHITE_SPACE) i++
        return if (i < tokens.size) i else null
    }

    private fun formatLine(original: String, tokens: List<Token>, depth: Int, options: DasmFormatOptions): String {
        val trimmed = original.trimEnd()
        if (tokens.isEmpty() || tokens.all { it.type == TokenType.WHITE_SPACE }) return ""

        val indented = tokens[0].type == TokenType.WHITE_SPACE
        val label = StringBuilder()
        var i = 0
        if (!indented) {
            if (tokens[0].type !in LABEL_TYPES) return trimmed // column-0 comment or something unusual
            label.append(tokens[0].text)
            i = 1
            if (i < tokens.size && tokens[i].type == DasmTypes.COLON) label.append(tokens[i++].text)
        }
        val gapStart = i
        while (i < tokens.size && tokens[i].type == TokenType.WHITE_SPACE) i++
        if (i >= tokens.size) return label.toString() // label alone
        val first = tokens[i]

        if (first.type == DasmTypes.COMMENT) {
            // label + comment: keep the gap; comment-only indented line: leave as is
            return if (indented) trimmed else label.toString() + joinText(tokens, gapStart, tokens.size).trimEnd()
        }
        if (first.type == DasmTypes.EQ) {
            // `name = value`: spacing kept as written (aligned `=` columns stay aligned); only number case applies
            if (indented) return trimmed
            return buildString {
                append(label)
                for (k in gapStart until tokens.size) append(caseNumber(tokens[k], options.hexCase, hexData = false))
            }.trimEnd()
        }
        if (first.type !in WORD_TYPES) return trimmed

        val word = if (first.type == DasmTypes.MNEMONIC) applyCase(first.text, options.mnemonicCase) else first.text
        val hexData = first.type == DasmTypes.DIRECTIVE && first.text.lowercase().removePrefix(".") == "hex"
        val (operands, comment) = splitOperands(tokens, i + 1, options, hexData)

        val target = (options.mnemonicColumn + depth * options.nestedIndent).coerceAtLeast(1)
        val split = options.splitLongLabels && label.length >= target &&
            (first.type == DasmTypes.MNEMONIC || first.type == DasmTypes.IDENTIFIER)
        return buildString {
            append(label)
            if (split) append('\n').append(padding(0, target, options)) else append(padding(label.length, target, options))
            append(word)
            if (operands.isNotEmpty()) append(' ').append(operands)
            append(comment)
        }.trimEnd()
    }

    /** Operand text (from [from], without surrounding whitespace) and the trailing comment with its original gap. */
    private fun splitOperands(tokens: List<Token>, from: Int, options: DasmFormatOptions, hexData: Boolean): Pair<String, String> {
        val commentIndex = (from until tokens.size).firstOrNull { tokens[it].type == DasmTypes.COMMENT } ?: tokens.size
        var start = from
        while (start < commentIndex && tokens[start].type == TokenType.WHITE_SPACE) start++
        var end = commentIndex
        while (end > start && tokens[end - 1].type == TokenType.WHITE_SPACE) end--
        val operands = StringBuilder()
        for (k in start until end) operands.append(caseNumber(tokens[k], options.hexCase, hexData))
        val comment = if (commentIndex < tokens.size) joinText(tokens, end, tokens.size) else ""
        return operands.toString() to comment
    }

    private fun joinText(tokens: List<Token>, from: Int, to: Int): String =
        buildString { for (k in from until to) append(tokens[k].text) }

    private fun caseNumber(token: Token, style: CaseStyle, hexData: Boolean): String {
        if (token.type != DasmTypes.NUMBER || style == CaseStyle.KEEP) return token.text
        val t = token.text
        return when {
            t.startsWith("$") -> "$" + applyCase(t.substring(1), style)
            t.length > 2 && (t.startsWith("0x") || t.startsWith("0X")) -> t.substring(0, 2) + applyCase(t.substring(2), style)
            hexData -> applyCase(t, style)
            else -> t
        }
    }

    private fun applyCase(text: String, style: CaseStyle): String = when (style) {
        CaseStyle.KEEP -> text
        CaseStyle.LOWER -> text.lowercase()
        CaseStyle.UPPER -> text.uppercase()
    }

    /** Whitespace from column [from] to [to]; at least one space if [from] is already at or past [to]. */
    private fun padding(from: Int, to: Int, options: DasmFormatOptions): String {
        if (from >= to) return " "
        if (!options.useTabs || options.tabSize <= 0) return " ".repeat(to - from)
        val sb = StringBuilder()
        var col = from
        while (true) {
            val nextStop = (col / options.tabSize + 1) * options.tabSize
            if (nextStop > to) break
            sb.append('\t'); col = nextStop
        }
        repeat(to - col) { sb.append(' ') }
        return sb.toString()
    }
}
