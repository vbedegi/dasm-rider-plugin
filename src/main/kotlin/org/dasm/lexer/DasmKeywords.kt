package org.dasm.lexer

import com.intellij.psi.tree.IElementType
import org.dasm.psi.DasmTypes

/**
 * Classifies the first word of an indented line: mnemonic, directive, or anything else (macro call).
 * Lists taken from the dasm sources: pseudo-ops from src/globals.c `Ops[]`, mnemonics from
 * src/mne6502.c (incl. undocumented opcodes) and src/mne65c02.c. Matching is case-insensitive;
 * a leading "." and a ".ext" suffix (dc.b, seg.u, lda.w) are allowed, as in dasm.
 */
object DasmKeywords {
    val DIRECTIVES: Set<String> = setOf(
        "list", "include", "seg", "hex", "err", "dc", "byte", "word", "long", "ds", "dv", "end", "trace",
        "org", "rorg", "rend", "align", "subroutine", "equ", "eqm", "set", "setstr", "setsym",
        "mac", "macro", "endm", "mexit", "ifconst", "ifnconst", "ifndef", "if", "else", "endif", "eif",
        "repeat", "repend", "echo", "processor", "incbin", "incdir",
    )

    /** 6502, documented. */
    val DOCUMENTED_MNEMONICS: Set<String> = setOf(
        "adc", "and", "asl", "bcc", "bcs", "beq", "bit", "bmi", "bne", "bpl", "brk", "bvc", "bvs", "clc",
        "cld", "cli", "clv", "cmp", "cpx", "cpy", "dec", "dex", "dey", "eor", "inc", "inx", "iny", "jmp",
        "jsr", "lda", "ldx", "ldy", "lsr", "nop", "ora", "pha", "php", "pla", "plp", "rol", "ror", "rti",
        "rts", "sbc", "sec", "sed", "sei", "sta", "stx", "sty", "tax", "tay", "tsx", "txa", "txs", "tya",
    )

    val MNEMONICS: Set<String> = DOCUMENTED_MNEMONICS + setOf(
        // 6502, undocumented (dasm names)
        "anc", "ane", "arr", "asr", "dcp", "isb", "las", "lax", "lxa", "rla", "rra", "sax", "sbx", "sha",
        "shs", "shx", "shy", "slo", "sre",
        // 65C02 additions
        "bra", "dea", "ina", "phx", "phy", "plx", "ply", "stp", "stz", "trb", "tsb", "wai",
    )

    @JvmStatic
    fun classify(text: CharSequence): IElementType {
        val word = text.toString().lowercase().removePrefix(".")
        if (word in DIRECTIVES) return DasmTypes.DIRECTIVE
        val base = word.substringBefore('.')
        val hasExtension = base.length < word.length
        if (hasExtension && base in DIRECTIVES) return DasmTypes.DIRECTIVE
        if (base in MNEMONICS) return DasmTypes.MNEMONIC
        return DasmTypes.IDENTIFIER
    }

    /** True if [name] is a mnemonic or directive (with or without leading "." / ".ext"). */
    @JvmStatic
    fun isKeyword(name: String): Boolean = classify(name) != DasmTypes.IDENTIFIER

    @JvmStatic
    fun isHexDirective(text: CharSequence): Boolean = text.toString().lowercase().removePrefix(".") == "hex"
}
