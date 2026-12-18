package org.dasm.run

import java.io.File

/**
 * Source line → addresses map read from a dasm listing (`-l`).
 *
 * Listing format (checked on real listings, dasm 2.20):
 * - `------- FILE <path> LEVEL <n> PASS <p>` enters a file (INCLUDE), `------- FILE <path>` returns to it;
 *   paths are as written in the INCLUDE, relative to dasm's working directory.
 * - A source line: `<line> <addr> [bytes] <source>`, tab-separated; comments, blank lines and constants are
 *   listed too.
 * - A macro call or INCLUDE line is listed with line number `0`; its real line is the previous listed line of
 *   that file + 1. An INCLUDE line is listed after the included file's FILE marker but belongs to the including
 *   file.
 * - A macro expansion follows its call: lines numbered 1, 2, … where line k is line `definition + k` of the file
 *   that defines the macro (`<n> <addr> mac <name>` is listed where the macro is defined). MEXIT is listed with
 *   the call's line number and ends the expansion (unless IF skipped it). A macro call gets the address of the
 *   first code its expansion generates, none if it generates no code.
 * - REPEAT bodies and macros expanded several times give one address per expansion.
 *
 * Both directions are built: line → addresses (breakpoints) and address → line (the debugger's PC).
 */
class DasmListing private constructor(
    private val addresses: Map<Pair<String, Int>, List<Int>>,
    private val origins: Map<Int, Origin>,
    private val code: Map<Pair<String, Int>, List<Code>>,
) {
    /** A source line: [file] (canonical path) and 1-based [line]. */
    data class SourceLine(val file: File, val line: Int)

    /**
     * Where the instruction at an address comes from: [line] is the line that generated it (inside a macro: the
     * macro body line), [calls] the macro call lines it was expanded from, outermost first (empty outside macros).
     */
    data class Origin(val line: SourceLine, val calls: List<SourceLine>)

    /**
     * Code assembled from a line, as listed: [address], [bytes] (at most 4 are listed; more are cut off), the
     * assembled [text] (in a macro expansion: with the arguments filled in) and the [source] line's text (in a
     * macro: the body line as listed at the definition). dasm lists both with the columns re-spaced and a label's
     * `:` dropped.
     */
    data class Code(val address: Int, val bytes: List<Int>, val text: String, val source: String = text)

    /** Code assembled from [line] (1-based) of [file], once per assembly (macro expansions, REPEAT); empty if none. */
    fun codeOf(file: File, line: Int): List<Code> = code[key(file) to line].orEmpty()

    /** [file] assembled some code in this build. */
    fun hasCode(file: File): Boolean = key(file).let { k -> code.keys.any { it.first == k } }

    /** Addresses assembled from [line] (1-based) of [file]; empty if none. */
    fun addressesOf(file: File, line: Int): List<Int> = addresses[key(file) to line].orEmpty()

    /**
     * The line whose code starts at [address] (an instruction or data start, as the PC is), or null if no listed
     * line starts there: outside the program, ROM, or the middle of an instruction.
     */
    fun originAt(address: Int): Origin? = origins[address]

    companion object {
        private val FILE_MARKER = Regex("""^-{7} FILE (.+?)(?: LEVEL (\d+) PASS \d+)?\s*$""")
        private val SOURCE_LINE = Regex("""^\s*(\d+)\s+([0-9a-fA-F]{4})\b(.*)$""")
        private val MACRO_DEF = Regex("""^\.?mac(?:ro)?\s+(\S+)""", RegexOption.IGNORE_CASE)

        /**
         * A line that generated code: after the address come two tabs, spaces, then the bytes
         * (`\t\t       a5 d0\t\t lda d0`). Labels, comments and skipped lines continue with more tabs,
         * constants with `????` and their value, lines skipped by IF with ` -`.
         */
        private val HAS_CODE = Regex("""^\t\t +[0-9a-fA-F]{2}(?: [0-9a-fA-F]{2})*(?:\s|$)""")

        /** A code line's byte column and source text (`\t\t       a9 06\t\t      lda\t#6`). */
        private val CODE_COLUMNS = Regex("""^\t\t +([0-9a-fA-F]{2}(?: [0-9a-fA-F]{2})*)\*? *\t(.*)$""")

        /**
         * Lines that show bytes but generate no code at their address: a constant with a known value (dasm prints
         * the value in the byte column, `00 a0   NAME = 160`), and ALIGN (listed with the address after the padding).
         */
        /** A line skipped by IF: ` -` in the byte column (`\t\t\t\t  -\t      mexit`). */
        private val SKIPPED = Regex("""^\t+ +-\t""")

        private val NOT_CODE = Regex("""^(?:\S+\s*(?:=|(?:equ|eqm|set|setstr|setsym)\b)|\.?align\b)""", RegexOption.IGNORE_CASE)

        private fun key(file: File): String = file.canonicalPath.lowercase()

        /** Parses [listing]; relative paths in it are resolved against [workDir] (where dasm ran). */
        fun parse(listing: String, workDir: File): DasmListing {
            val lines = listing.lines()
            val paths = mutableMapOf<String, String>() // file key → canonical path (original case), for SourceLine

            // Pass 1: where each macro is defined (file key, line of the MAC directive, body length).
            data class MacroDef(val file: String, val line: Int, var bodyLength: Int = 0)
            val macros = mutableMapOf<String, MacroDef>()
            val bodyTexts = mutableMapOf<Pair<String, Int>, String>() // macro body lines as listed at the definition
            run {
                val files = ArrayDeque<String>()
                var open: MacroDef? = null
                for (raw in lines) {
                    FILE_MARKER.find(raw)?.let { m -> enterFile(files, m, workDir, paths); continue }
                    val m = SOURCE_LINE.find(raw) ?: continue
                    val number = m.groupValues[1].toInt()
                    if (number == 0 || files.isEmpty()) continue
                    val source = sourceText(m.groupValues[3])
                    val word = source.substringBefore(' ').substringBefore('\t').lowercase().removePrefix(".")
                    MACRO_DEF.find(source)?.let { d ->
                        val def = MacroDef(files.last(), number)
                        macros[d.groupValues[1].lowercase()] = def
                        open = def
                        return@let
                    }
                    if (word == "endm") {
                        open?.let { it.bodyLength = number - it.line - 1 }
                        open = null
                    }
                    // A body line at the definition: no bytes, `????` while the address is unknown.
                    if (open != null) bodyTexts.putIfAbsent(files.last() to number, m.groupValues[3].trim().removePrefix("????").trim())
                }
            }

            // Pass 2: addresses.
            val result = mutableMapOf<Pair<String, Int>, MutableList<Int>>()
            val origins = mutableMapOf<Int, Origin>()
            val codes = mutableMapOf<Pair<String, Int>, MutableList<Code>>()
            fun source(file: String, line: Int) = SourceLine(File(paths.getValue(file)), line)
            fun addCode(file: String, line: Int, address: Int, rest: String, source: String? = null) {
                val columns = CODE_COLUMNS.find(rest) ?: return
                val bytes = columns.groupValues[1].split(' ').map { it.toInt(16) }
                val text = columns.groupValues[2]
                codes.getOrPut(file to line) { mutableListOf() } += Code(address, bytes, text, source ?: text)
            }
            fun add(file: String, line: Int, address: Int) {
                val list = result.getOrPut(file to line) { mutableListOf() }
                if (address !in list) list += address
            }

            val files = ArrayDeque<String>()
            val lastLine = mutableMapOf<String, Int>() // last listed line per file (outside expansions)
            // Open macro expansions, innermost last: definition + how many body lines were seen.
            // [callFile]: the call line's file key; [addressed]: the call line has its expansion's first code address.
            data class Expansion(val def: MacroDef, val call: SourceLine, val callFile: String, var last: Int = 0, var addressed: Boolean = false)
            val expansions = ArrayDeque<Expansion>()

            for (raw in lines) {
                FILE_MARKER.find(raw)?.let { m -> enterFile(files, m, workDir, paths); expansions.clear(); continue }
                val m = SOURCE_LINE.find(raw) ?: continue
                if (files.isEmpty()) continue
                val number = m.groupValues[1].toInt()
                val address = m.groupValues[2].toInt(16)
                // Macro call / INCLUDE lines have no byte column, only `????` while a value is still unknown.
                val source = if (number == 0) m.groupValues[3].trim().removePrefix("????").trim().replace(Regex("\\s+"), " ") else sourceText(m.groupValues[3])
                val file = files.last()
                val word = source.split(' ', '\t').let { words ->
                    fun word(i: Int) = words.getOrNull(i).orEmpty().lowercase().removePrefix(".")
                    // A macro call with a label in front (`.done popregs`): the label is listed first.
                    val labelled = number == 0 && word(0) != "include" && macros[word(0).substringBefore('.')] == null &&
                        macros[word(1).substringBefore('.')] != null
                    if (labelled) word(1) else word(0)
                }

                if (number == 0 && word == "include" && files.size >= 2) {
                    // Listed after the included file's marker: a line of the including file.
                    val parent = files[files.size - 2]
                    lastLine[parent] = (lastLine[parent] ?: 0) + 1
                    continue
                }
                if (number != 0 && word == "mexit" && expansions.isNotEmpty() && !SKIPPED.containsMatchIn(m.groupValues[3])) {
                    expansions.removeLast()
                    continue
                }

                // Leave expansions that this line no longer belongs to: a finished one (all body lines seen),
                // or one whose numbering this line doesn't continue.
                while (expansions.isNotEmpty()) {
                    val e = expansions.last()
                    val finished = e.last >= e.def.bodyLength
                    val continues = if (number == 0) !finished else number > e.last && number <= e.def.bodyLength
                    if (continues) break
                    expansions.removeLast()
                }

                if (number == 0) {
                    // Macro call or INCLUDE line: the line after the previous one of the same context.
                    val callLine = expansions.lastOrNull()?.let { e -> e.def.file to e.def.line + e.last + 1 }
                        ?: (file to (lastLine[file] ?: 0) + 1)
                    if (expansions.isEmpty()) lastLine[file] = callLine.second
                    else expansions.last().last++
                    // A known macro's call line gets its address from the expansion's first code.
                    val def = macros[word.substringBefore('.')]
                    if (def != null) expansions.addLast(Expansion(def, source(callLine.first, callLine.second), callLine.first))
                    else if (word != "include") add(callLine.first, callLine.second, address)
                    continue
                }

                // Only lines that generated code get an address: this leaves out comments, labels alone,
                // constants, lines skipped by IF, and macro bodies at their definition.
                val code = HAS_CODE.containsMatchIn(m.groupValues[3]) && !NOT_CODE.containsMatchIn(source)
                val inner = expansions.lastOrNull()
                if (inner != null) {
                    inner.last = number
                    if (code) {
                        for (e in expansions) if (!e.addressed) { add(e.callFile, e.call.line, address); e.addressed = true }
                        add(inner.def.file, inner.def.line + number, address)
                        val bodyLine = inner.def.file to inner.def.line + number
                        // Without the definition's text (not listed) the source is unknown: such code is not matched.
                        addCode(bodyLine.first, bodyLine.second, address, m.groupValues[3], bodyTexts[bodyLine] ?: "\u0000")
                        origins.putIfAbsent(address, Origin(source(inner.def.file, inner.def.line + number), expansions.map { it.call }))
                    }
                } else {
                    lastLine[file] = number
                    if (code) {
                        add(file, number, address)
                        addCode(file, number, address, m.groupValues[3])
                        origins.putIfAbsent(address, Origin(source(file, number), emptyList()))
                    }
                }
            }
            return DasmListing(result, origins, codes)
        }

        private fun enterFile(files: ArrayDeque<String>, m: MatchResult, workDir: File, paths: MutableMap<String, String>) {
            val path = m.groupValues[1].trim().replace('\\', File.separatorChar).replace('/', File.separatorChar)
            val file = File(path).let { if (it.isAbsolute) it else File(workDir, path) }
            val k = key(file)
            paths.putIfAbsent(k, file.canonicalPath)
            val level = m.groupValues[2].toIntOrNull()
            if (level != null) {
                while (files.size >= level) files.removeLast()
                files.addLast(k)
            } else {
                // Back from an include: return to that file.
                while (files.isNotEmpty() && files.last() != k) files.removeLast()
                if (files.isEmpty()) files.addLast(k)
            }
        }

        /** The source part of a listed line: after the address and the byte columns. */
        private fun sourceText(rest: String): String {
            // Columns are tab-separated; the source is the last tab-separated chunk(s) after the bytes.
            val chunks = rest.split('\t').map { it.trim() }.filter { it.isNotEmpty() }
            // Drop leading chunks that are only hex bytes / "????" (byte column, constant value); more than four
            // bytes are shown as four and a `*`.
            val sourceChunks = chunks.dropWhile { chunk -> chunk.split(' ').all { it.matches(Regex("[0-9a-fA-F?]{2,4}\\*?")) } }
            return sourceChunks.joinToString(" ")
        }
    }
}
