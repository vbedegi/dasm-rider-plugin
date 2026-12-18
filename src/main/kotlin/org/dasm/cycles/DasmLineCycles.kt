package org.dasm.cycles

import org.dasm.cycles.DasmCycles.Cycles
import org.dasm.cycles.DasmCycles.Opcode
import org.dasm.run.DasmListing
import java.io.File

/**
 * Cycles of a source line from the last build's listing. Only where the listing says for sure: the line's current
 * text must equal the text listed for it (else it was edited since the build: no answer), and the listed mnemonic
 * must be the opcode's (so data lines such as `dc.b $a9` don't count). A line assembled several times (macro
 * body, REPEAT) gets the range over all of them.
 */
object DasmLineCycles {
    /** [cycles] of the line, its [opcode] (the first assembly's), assembled [count] times. */
    data class LineCycles(val cycles: Cycles, val opcode: Opcode, val count: Int)

    fun of(listing: DasmListing, file: File, line: Int, text: String): LineCycles? {
        val codes = listing.codeOf(file, line)
        if (codes.isEmpty()) return null
        val current = normalize(text)
        var result: LineCycles? = null
        for (code in codes) {
            if (normalize(code.source) != current) return null
            val opcode = code.bytes.firstOrNull()?.let { DasmCycles.opcode(it) } ?: return null
            if (!mnemonicMatches(code.text, opcode)) return null
            val cycles = DasmCycles.of(code.address, code.bytes) ?: return null
            result = result?.let { LineCycles(it.cycles.merge(cycles), it.opcode, it.count + 1) } ?: LineCycles(cycles, opcode, 1)
        }
        return result
    }

    /** A selection's lines: the instructions' cycles, and how many lines with code (or a macro call) aren't counted. */
    data class Total(val instructions: List<LineCycles>, val notCounted: Int) {
        val min: Int get() = instructions.sumOf { it.cycles.min }
        val max: Int get() = instructions.sumOf { it.cycles.max }
        val branches: Boolean get() = instructions.any { it.cycles.branch }
    }

    /** [lines]: 1-based line number → current text. */
    fun total(listing: DasmListing, file: File, lines: Map<Int, String>): Total {
        val counted = mutableListOf<LineCycles>()
        var notCounted = 0
        for ((line, text) in lines) {
            val cycles = of(listing, file, line, text)
            if (cycles != null) counted += cycles
            else if (listing.addressesOf(file, line).isNotEmpty()) notCounted++
        }
        return Total(counted, notCounted)
    }

    /**
     * For comparing a source line with its listed text: without the comment, a leading label's `:` and all
     * whitespace (dasm re-spaces the columns).
     */
    fun normalize(text: String): String {
        val code = withoutComment(text).trim()
        val first = code.substringBefore(' ').substringBefore('\t')
        val unlabeled = if (first.endsWith(':')) first.dropLast(1) + code.substring(first.length) else code
        return unlabeled.filterNot { it.isWhitespace() }
    }

    /** The text before a `;` that is not inside quotes. */
    private fun withoutComment(text: String): String {
        var quote: Char? = null
        for ((i, c) in text.withIndex()) {
            when {
                quote != null -> if (c == quote) quote = null
                c == '"' || c == '\'' -> quote = c
                c == ';' -> return text.substring(0, i)
            }
        }
        return text
    }

    /** The listed line's mnemonic (first or second word: after a label) is [opcode]'s. */
    private fun mnemonicMatches(text: String, opcode: Opcode): Boolean {
        val names = if (opcode.mnemonic == "lxa") setOf("lxa", "lax") else setOf(opcode.mnemonic)
        val words = withoutComment(text).trim().split(Regex("\\s+")).take(2)
        return words.any { it.lowercase().removePrefix(".").substringBefore('.') in names }
    }
}
