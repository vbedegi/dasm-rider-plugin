package org.dasm.debug

import org.dasm.lexer.DasmLexerAdapter
import org.dasm.psi.DasmTypes
import org.dasm.run.DasmViceLabels

/**
 * The program's symbols (dasm's `-s` file) for watches and hover.
 *
 * Globals are looked up by name. Locals are written in the editor as `.name` or `name$` but stored by dasm as
 * `<n>.name` / `<n>$name$` (n = SUBROUTINE/macro counter, not known from the source); among the locals with that
 * name, the ones in the same scope as the PC are preferred (scope owner = nearest global symbol at or below the
 * address), and of those the one closest to the PC (a macro's locals share the scope of the routine it's called in).
 */
class DasmSymbols(symbols: List<DasmViceLabels.Symbol>) {
    private val globals = symbols.filter { !isLocal(it.name) }.associate { it.name to it.value }
    private val globalsByValue = globals.entries.sortedBy { it.value }
    private val locals: Map<String, List<Int>> = symbols.filter { isLocal(it.name) }
        .groupBy({ localName(it.name) }, { it.value })

    fun resolve(name: String, pc: Int): Int? {
        globals[name]?.let { return it }
        val candidates = locals[name] ?: return null
        if (candidates.size == 1) return candidates[0]
        val scope = ownerOf(pc)
        val inScope = candidates.filter { ownerOf(it) == scope }.ifEmpty { candidates }
        return inScope.minByOrNull { Math.abs(it - pc) }
    }

    private fun ownerOf(address: Int): String? = globalsByValue.lastOrNull { it.value <= address }?.key

    companion object {
        fun parse(symbolFile: String) = DasmSymbols(DasmViceLabels.parse(symbolFile))

        private fun isLocal(name: String) = Regex("^\\d+[.$].+").matches(name)

        /** `10.l01` → `.l01`; `3$1$` → `1$`. */
        private fun localName(name: String): String {
            val rest = name.dropWhile { it.isDigit() }
            return if (rest.startsWith(".")) rest else rest.removePrefix("$")
        }
    }
}

/**
 * A watch expression: `term {(+|-) term} [, length]`, where a term is a number (`$ff00`, `0xff00`, `%1010`,
 * decimal) or a symbol. Without a length the value is shown with the byte and word at that address; with a length
 * (up to 4096) the memory from there as hex rows (`$ff00,32` shows the TED registers).
 */
data class DasmWatch(val address: Int, val length: Int?) {
    companion object {
        const val MAX_LENGTH = 4096
        private val TOKEN = Regex("""\s*(\$[0-9a-fA-F]+|0x[0-9a-fA-F]+|%[01]+|\d+\$|\d+|[A-Za-z_.][\w.]*\$?|[+\-,])""")

        /** Parses [text]; symbols through [resolve]. Throws [IllegalArgumentException] with a readable message. */
        fun parse(text: String, resolve: (String) -> Int?): DasmWatch {
            val tokens = mutableListOf<String>()
            var pos = 0
            val trimmed = text.trim()
            while (pos < trimmed.length) {
                val m = TOKEN.matchAt(trimmed, pos) ?: throw IllegalArgumentException("Can't read '${trimmed.substring(pos).trim()}'")
                tokens += m.groupValues[1]
                pos = m.range.last + 1
                while (pos < trimmed.length && trimmed[pos].isWhitespace()) pos++
            }
            if (tokens.isEmpty()) throw IllegalArgumentException("Empty expression")
            var i = 0
            fun term(): Int {
                val t = tokens.getOrNull(i++) ?: throw IllegalArgumentException("Expression ends too early")
                return number(t) ?: resolve(t) ?: throw IllegalArgumentException("Unknown symbol '$t'")
            }
            var value = term()
            while (i < tokens.size && tokens[i] in setOf("+", "-")) {
                val op = tokens[i++]
                value = if (op == "+") value + term() else value - term()
            }
            var length: Int? = null
            if (i < tokens.size && tokens[i] == ",") {
                i++
                length = term()
                if (length !in 1..MAX_LENGTH) throw IllegalArgumentException("Length must be 1..$MAX_LENGTH")
            }
            if (i < tokens.size) throw IllegalArgumentException("Unexpected '${tokens[i]}'")
            return DasmWatch(value and 0xffff, length)
        }

        private fun number(t: String): Int? = when {
            t.startsWith("$") && t.length > 1 -> t.substring(1).toIntOrNull(16)
            t.startsWith("0x") -> t.substring(2).toIntOrNull(16)
            t.startsWith("%") -> t.substring(1).toIntOrNull(2)
            t.all { it.isDigit() } -> t.toIntOrNull()
            else -> null
        }
    }
}

/**
 * Hover on a number: only a number in an instruction's operand that isn't immediate (`lda $ff07`, `sta ($fb),y`).
 * Numbers after directives (`dc.b $20`, `org $1000`), in macro calls and after `#` (`lda #$07`) aren't addresses.
 */
object DasmHoverAddress {
    /** The range of the address number at [column] of [line], or null. */
    fun rangeAt(line: String, column: Int): IntRange? {
        val lexer = DasmLexerAdapter()
        lexer.start(line)
        var instruction = false
        var immediate = false
        while (lexer.tokenType != null) {
            val type = lexer.tokenType
            when {
                column in lexer.tokenStart until lexer.tokenEnd ->
                    return if (type == DasmTypes.NUMBER && instruction && !immediate) lexer.tokenStart until lexer.tokenEnd else null
                type == DasmTypes.MNEMONIC -> instruction = true
                type == DasmTypes.HASH -> immediate = true
            }
            lexer.advance()
        }
        return null
    }
}

/**
 * Callers guessed from the 6502 stack (nothing records them): from SP+1 up, a word whose value − 2 is the start of a
 * JSR instruction in the program is a return address; a status byte (bit 5 set, B clear) followed by a word that is
 * the start of a code line is an interrupt frame. Other bytes (pushed registers, data) are skipped.
 */
object DasmCallStack {
    enum class Kind { JSR, INTERRUPT }

    /** [address]: the JSR instruction, or the instruction the interrupt came before. */
    data class Caller(val kind: Kind, val address: Int)

    const val MAX_CALLERS = 32

    /**
     * [stack] is $0100-$01ff, [sp] the stack pointer; [isCodeStart] tells whether a code line starts at an address,
     * [opcodeAt] reads one byte of memory.
     */
    fun guess(stack: ByteArray, sp: Int, isCodeStart: (Int) -> Boolean, opcodeAt: (Int) -> Int): List<Caller> {
        fun byte(pos: Int) = stack[pos - 0x100].toInt() and 0xff
        val callers = mutableListOf<Caller>()
        var pos = 0x100 + sp + 1
        while (pos <= 0x1ff && callers.size < MAX_CALLERS) {
            if (pos + 1 <= 0x1ff) {
                val jsr = ((byte(pos) or (byte(pos + 1) shl 8)) - 2) and 0xffff
                if (isCodeStart(jsr) && opcodeAt(jsr) == JSR_OPCODE) {
                    callers += Caller(Kind.JSR, jsr)
                    pos += 2
                    continue
                }
            }
            if (pos + 2 <= 0x1ff) {
                val status = byte(pos)
                val interrupted = byte(pos + 1) or (byte(pos + 2) shl 8)
                if (status and 0x20 != 0 && status and 0x10 == 0 && isCodeStart(interrupted)) {
                    callers += Caller(Kind.INTERRUPT, interrupted)
                    pos += 3
                    continue
                }
            }
            pos++
        }
        return callers
    }

    private const val JSR_OPCODE = 0x20
}
