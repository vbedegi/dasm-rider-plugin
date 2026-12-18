package org.dasm.cycles

/**
 * 6502 (NMOS) instruction timing, undocumented opcodes included. The Plus/4's 7501/8501 has the
 * same core; the TED's stolen cycles (DMA, single clock in the display area) come on top and are not counted.
 *
 * Table: www.oxyron.de/html/opcodes02.html, cross-checked against www.masswerk.at/6502/6502_instruction_set.html
 * (equal for all 256 opcodes, 2026-12-05; the masswerk values are in DasmCyclesTest). Names are dasm's
 * (src/mne6502.c): asr = ALR, ane = XAA, isb = ISC, sbx = AXS, sha = AHX, shs = TAS, lxa = LAX #imm.
 */
object DasmCycles {
    /** Addressing modes as in the table, with how they're shown. */
    private val MODES = mapOf(
        "imp" to "", "imm" to "#imm", "zp" to "zp", "zpx" to "zp,X", "zpy" to "zp,Y", "izx" to "(zp,X)", "izy" to "(zp),Y",
        "abs" to "abs", "abx" to "abs,X", "aby" to "abs,Y", "ind" to "(abs)", "rel" to "rel",
    )

    /** One opcode: dasm [mnemonic], addressing [mode], [base] cycles; [pageCross]: +1 if the indexed address crosses a page. */
    data class Opcode(val mnemonic: String, val mode: String, val base: Int, val pageCross: Boolean, val branch: Boolean) {
        val modeText: String get() = MODES.getValue(mode)
    }

    /**
     * Cycles of one instruction (or a line assembled several times, merged): [min]..[max]. For a branch [min] is
     * not taken and [takenMin]..[max] taken; [pageCross]: +1 possible on an indexed page cross.
     */
    data class Cycles(val min: Int, val max: Int, val branch: Boolean = false, val takenMin: Int = max, val pageCross: Boolean = false) {
        /** Inlay text: `4`, `4-5`, `2/3`, `2/3-4`. */
        val text: String
            get() = when {
                branch -> "$min/" + if (takenMin == max) "$max" else "$takenMin-$max"
                min == max -> "$min"
                else -> "$min-$max"
            }

        fun merge(other: Cycles) = Cycles(
            minOf(min, other.min), maxOf(max, other.max), branch || other.branch,
            minOf(takenMin, other.takenMin), pageCross || other.pageCross,
        )
    }

    private val TABLE: List<Opcode?> = listOf(
        "brk imp 7", "ora izx 6", "jam", "slo izx 8", "nop zp 3", "ora zp 3", "asl zp 5", "slo zp 5",  // $00
        "php imp 3", "ora imm 2", "asl imp 2", "anc imm 2", "nop abs 4", "ora abs 4", "asl abs 6", "slo abs 6",  // $08
        "bpl rel 2b", "ora izy 5+", "jam", "slo izy 8", "nop zpx 4", "ora zpx 4", "asl zpx 6", "slo zpx 6",  // $10
        "clc imp 2", "ora aby 4+", "nop imp 2", "slo aby 7", "nop abx 4+", "ora abx 4+", "asl abx 7", "slo abx 7",  // $18
        "jsr abs 6", "and izx 6", "jam", "rla izx 8", "bit zp 3", "and zp 3", "rol zp 5", "rla zp 5",  // $20
        "plp imp 4", "and imm 2", "rol imp 2", "anc imm 2", "bit abs 4", "and abs 4", "rol abs 6", "rla abs 6",  // $28
        "bmi rel 2b", "and izy 5+", "jam", "rla izy 8", "nop zpx 4", "and zpx 4", "rol zpx 6", "rla zpx 6",  // $30
        "sec imp 2", "and aby 4+", "nop imp 2", "rla aby 7", "nop abx 4+", "and abx 4+", "rol abx 7", "rla abx 7",  // $38
        "rti imp 6", "eor izx 6", "jam", "sre izx 8", "nop zp 3", "eor zp 3", "lsr zp 5", "sre zp 5",  // $40
        "pha imp 3", "eor imm 2", "lsr imp 2", "asr imm 2", "jmp abs 3", "eor abs 4", "lsr abs 6", "sre abs 6",  // $48
        "bvc rel 2b", "eor izy 5+", "jam", "sre izy 8", "nop zpx 4", "eor zpx 4", "lsr zpx 6", "sre zpx 6",  // $50
        "cli imp 2", "eor aby 4+", "nop imp 2", "sre aby 7", "nop abx 4+", "eor abx 4+", "lsr abx 7", "sre abx 7",  // $58
        "rts imp 6", "adc izx 6", "jam", "rra izx 8", "nop zp 3", "adc zp 3", "ror zp 5", "rra zp 5",  // $60
        "pla imp 4", "adc imm 2", "ror imp 2", "arr imm 2", "jmp ind 5", "adc abs 4", "ror abs 6", "rra abs 6",  // $68
        "bvs rel 2b", "adc izy 5+", "jam", "rra izy 8", "nop zpx 4", "adc zpx 4", "ror zpx 6", "rra zpx 6",  // $70
        "sei imp 2", "adc aby 4+", "nop imp 2", "rra aby 7", "nop abx 4+", "adc abx 4+", "ror abx 7", "rra abx 7",  // $78
        "nop imm 2", "sta izx 6", "nop imm 2", "sax izx 6", "sty zp 3", "sta zp 3", "stx zp 3", "sax zp 3",  // $80
        "dey imp 2", "nop imm 2", "txa imp 2", "ane imm 2", "sty abs 4", "sta abs 4", "stx abs 4", "sax abs 4",  // $88
        "bcc rel 2b", "sta izy 6", "jam", "sha izy 6", "sty zpx 4", "sta zpx 4", "stx zpy 4", "sax zpy 4",  // $90
        "tya imp 2", "sta aby 5", "txs imp 2", "shs aby 5", "shy abx 5", "sta abx 5", "shx aby 5", "sha aby 5",  // $98
        "ldy imm 2", "lda izx 6", "ldx imm 2", "lax izx 6", "ldy zp 3", "lda zp 3", "ldx zp 3", "lax zp 3",  // $a0
        "tay imp 2", "lda imm 2", "tax imp 2", "lxa imm 2", "ldy abs 4", "lda abs 4", "ldx abs 4", "lax abs 4",  // $a8
        "bcs rel 2b", "lda izy 5+", "jam", "lax izy 5+", "ldy zpx 4", "lda zpx 4", "ldx zpy 4", "lax zpy 4",  // $b0
        "clv imp 2", "lda aby 4+", "tsx imp 2", "las aby 4+", "ldy abx 4+", "lda abx 4+", "ldx aby 4+", "lax aby 4+",  // $b8
        "cpy imm 2", "cmp izx 6", "nop imm 2", "dcp izx 8", "cpy zp 3", "cmp zp 3", "dec zp 5", "dcp zp 5",  // $c0
        "iny imp 2", "cmp imm 2", "dex imp 2", "sbx imm 2", "cpy abs 4", "cmp abs 4", "dec abs 6", "dcp abs 6",  // $c8
        "bne rel 2b", "cmp izy 5+", "jam", "dcp izy 8", "nop zpx 4", "cmp zpx 4", "dec zpx 6", "dcp zpx 6",  // $d0
        "cld imp 2", "cmp aby 4+", "nop imp 2", "dcp aby 7", "nop abx 4+", "cmp abx 4+", "dec abx 7", "dcp abx 7",  // $d8
        "cpx imm 2", "sbc izx 6", "nop imm 2", "isb izx 8", "cpx zp 3", "sbc zp 3", "inc zp 5", "isb zp 5",  // $e0
        "inx imp 2", "sbc imm 2", "nop imp 2", "sbc imm 2", "cpx abs 4", "sbc abs 4", "inc abs 6", "isb abs 6",  // $e8
        "beq rel 2b", "sbc izy 5+", "jam", "isb izy 8", "nop zpx 4", "sbc zpx 4", "inc zpx 6", "isb zpx 6",  // $f0
        "sed imp 2", "sbc aby 4+", "nop imp 2", "isb aby 7", "nop abx 4+", "sbc abx 4+", "inc abx 7", "isb abx 7",  // $f8
    ).map { e ->
        if (e == "jam") return@map null
        val (mnemonic, mode, cycles) = e.split(' ')
        Opcode(mnemonic, mode, cycles.trimEnd('+', 'b').toInt(), cycles.endsWith('+'), cycles.endsWith('b'))
    }

    /** The opcode's entry; null for JAM. */
    fun opcode(opcode: Int): Opcode? = TABLE[opcode and 0xff]

    /** Instruction length in bytes from the addressing mode. */
    fun length(op: Opcode): Int = when (op.mode) {
        "imp" -> 1
        "abs", "abx", "aby", "ind" -> 3
        else -> 2
    }

    /**
     * Cycles of the instruction [bytes] (opcode and operand, as assembled) at [address]; null for JAM or if
     * [bytes] is not a whole instruction. Exact where the bytes tell: a branch's target page; `abs,X` / `abs,Y`
     * from a page start (low byte `$00`) never crosses a page.
     */
    fun of(address: Int, bytes: List<Int>): Cycles? {
        val op = bytes.firstOrNull()?.let { opcode(it) } ?: return null
        if (bytes.size != length(op)) return null
        if (op.branch) {
            val next = (address + 2) and 0xffff
            val target = (next + bytes[1].toByte()) and 0xffff
            val taken = op.base + 1 + if (target shr 8 != next shr 8) 1 else 0
            return Cycles(op.base, taken, branch = true, takenMin = taken)
        }
        val mayCross = op.pageCross && !(op.mode in setOf("abx", "aby") && bytes[1] == 0)
        return Cycles(op.base, op.base + if (mayCross) 1 else 0, pageCross = mayCross)
    }

    /** Sum over instructions (a selection): every branch not taken for the minimum, taken for the maximum. */
    fun sum(all: List<Cycles>): Pair<Int, Int> = all.sumOf { it.min } to all.sumOf { it.max }
}
