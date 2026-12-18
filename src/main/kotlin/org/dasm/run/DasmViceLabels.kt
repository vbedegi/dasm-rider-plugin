package org.dasm.run

/**
 * Converts a dasm symbol file (`-s`) into VICE monitor label commands (`al C:2dfd .irqmain`).
 *
 * dasm writes one symbol per line: `name  value(hex)  [flags]`, between a `--- Symbol List` header and an
 * `--- End of Symbol List.` footer. VICE (checked with 3.9) only accepts labels that start with `.` followed by
 * a letter and contain no further dots or `$`; others are dropped silently. So:
 * - globals are kept as they are (`irqmain`);
 * - locals, written by dasm as `<n>.name` (n = SUBROUTINE/macro counter), become `<owner>_<name>`, where the
 *   owner is the nearest global symbol at or below the local's address (`10.l01` → `irqmain_l01`);
 * - dollar labels (`<n>$name$`) become `<owner>_<name>` with `$` replaced by `d` (`1$` → `irqmain_1d`);
 * - any other character VICE rejects becomes `_`; a name that doesn't start with a letter gets an `L` prefix;
 * - duplicate names get `_2`, `_3`, …; unresolved symbols (`????`) are skipped.
 * Constants are included too (dasm doesn't mark them); they only show where an operand equals their value.
 */
object DasmViceLabels {
    data class Symbol(val name: String, val value: Int)

    fun parse(symbolFile: String): List<Symbol> = symbolFile.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("---") && !it.contains("????") }
        .mapNotNull { line ->
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 2) return@mapNotNull null
            val value = parts[1].toIntOrNull(16) ?: return@mapNotNull null
            Symbol(parts[0], value)
        }
        .toList()

    /** VICE `al` commands, one per symbol, sorted by address. */
    fun toViceCommands(symbols: List<Symbol>): List<String> {
        val globals = symbols.filter { !isLocal(it.name) && !isDollar(it.name) }.sortedBy { it.value }
        val used = mutableMapOf<String, Int>()
        return symbols.sortedWith(compareBy({ it.value }, { it.name })).map { symbol ->
            val base = when {
                isLocal(symbol.name) -> ownerPrefix(globals, symbol.value) + symbol.name.substringAfter('.')
                isDollar(symbol.name) -> ownerPrefix(globals, symbol.value) + symbol.name.substringAfter('$').replace('$', 'd')
                else -> symbol.name
            }
            val name = unique(sanitize(base), used)
            "al C:%04x .%s".format(symbol.value and 0xffff, name)
        }
    }

    fun convert(symbolFile: String): String = toViceCommands(parse(symbolFile)).joinToString("\n", postfix = "\n")

    /** dasm writes locals as `<digits>.name`. */
    private fun isLocal(name: String) = Regex("^\\d+\\..+").matches(name)

    /** dasm writes dollar labels as `<digits>$name$`. */
    private fun isDollar(name: String) = Regex("^\\d+\\$.+").matches(name)

    private fun ownerPrefix(globals: List<Symbol>, value: Int): String =
        globals.lastOrNull { it.value <= value }?.let { sanitize(it.name) + "_" } ?: ""

    private fun sanitize(name: String): String {
        val cleaned = name.map { if (it.isLetterOrDigit() || it == '_') it else '_' }.joinToString("")
        return if (cleaned.firstOrNull()?.isLetter() == true) cleaned else "L$cleaned"
    }

    private fun unique(name: String, used: MutableMap<String, Int>): String {
        val count = (used[name] ?: 0) + 1
        used[name] = count
        return if (count == 1) name else "${name}_$count"
    }
}
