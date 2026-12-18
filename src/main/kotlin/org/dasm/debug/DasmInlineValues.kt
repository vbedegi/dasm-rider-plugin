package org.dasm.debug

import org.dasm.lexer.DasmKeywords

/**
 * Inline values while stopped: which symbol a source line reads or writes, shown at the end of the line with its
 * current value. Text based (it runs on the debugger's thread for the lines around the current one).
 */
object DasmInlineOperands {
    enum class Kind { BYTE, WORD }

    data class Operand(val name: String, val kind: Kind)

    /** Instructions with no memory operand to show: branches and jumps / calls (code addresses, not data). */
    private val NO_DATA = setOf("bcc", "bcs", "beq", "bmi", "bne", "bpl", "bvc", "bvs", "bra", "jsr", "brk")

    private val NAME = Regex("""(?:[A-Za-z_.][\w.]*|\d+\$)""")
    private val INDIRECT_Y = Regex("""\(\s*(${NAME.pattern})\s*\)\s*,\s*[yY]""")
    private val INDIRECT_X = Regex("""\(\s*(${NAME.pattern})\s*,\s*[xX]\s*\)""")
    private val INDIRECT = Regex("""\(\s*(${NAME.pattern})\s*\)""")

    /**
     * The memory operand of an instruction line: `lda counter` → byte at `counter`; `lda (ptr),y`, `sta (ptr,x)`,
     * `jmp (vector)` → the pointer word at `ptr`. Null for immediate (`#`), indexed (`table,x`: the address
     * depends on X), expressions (`ptr+1`), accumulator and implied instructions, branches and plain JMP / JSR.
     */
    fun of(line: String): Operand? {
        val code = stripComment(line)
        if (code.isBlank()) return null
        // A label at column 0 comes first (`.loop lda (ptr),y`).
        val labelled = !code[0].isWhitespace()
        val words = code.trim().split(Regex("\\s+"), limit = if (labelled) 3 else 2)
        val mnemonic = words.getOrNull(if (labelled) 1 else 0)?.lowercase()?.substringBefore('.') ?: return null
        if (mnemonic !in DasmKeywords.MNEMONICS || mnemonic in NO_DATA) return null
        val operand = words.getOrNull(if (labelled) 2 else 1)?.filterNot { it.isWhitespace() } ?: return null
        if (operand.startsWith("#")) return null
        INDIRECT_Y.matchEntire(operand)?.let { return Operand(it.groupValues[1], Kind.WORD) }
        INDIRECT_X.matchEntire(operand)?.let { return Operand(it.groupValues[1], Kind.WORD) }
        INDIRECT.matchEntire(operand)?.let { return Operand(it.groupValues[1], Kind.WORD) }
        if (mnemonic == "jmp") return null
        if (!NAME.matches(operand) || operand.equals("a", ignoreCase = true)) return null
        return Operand(operand, Kind.BYTE)
    }

    private fun stripComment(line: String): String {
        var quoted = false
        for ((i, c) in line.withIndex()) {
            if (c == '"') quoted = !quoted
            if (c == ';' && !quoted) return line.substring(0, i)
        }
        return line
    }

    /** `$41` for a byte, `$1203` for a pointer word: hex only, inline text stays short. */
    fun text(kind: Kind, memory: ByteArray, address: Int): String {
        fun byte(a: Int) = memory[a and 0xffff].toInt() and 0xff
        return when (kind) {
            Kind.BYTE -> "$%02x".format(byte(address))
            Kind.WORD -> "$%04x".format(byte(address) or (byte(address + 1) shl 8))
        }
    }
}
