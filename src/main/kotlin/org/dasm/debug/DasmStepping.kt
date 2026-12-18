package org.dasm.debug

import org.dasm.run.DasmListing
import org.dasm.run.DasmListing.SourceLine

/**
 * Source-level frames and stepping rules, independent of VICE and the IDE.
 *
 * Frames are listed outermost first: the macro call lines the PC's code was expanded from, then the line itself
 * ([DasmListing.Origin]). Like inline frames in gdb, a PC at the **first** instruction of a macro expansion is
 * shown at the call line (nothing of the macro has run yet): Step Over then runs the whole expansion, Step Into
 * enters it without running anything.
 */
object DasmStepping {
    /** All frames for [pc], outermost first; empty if no source line starts at [pc] (ROM, data, mid-instruction). */
    fun fullFrames(listing: DasmListing, pc: Int): List<SourceLine> =
        listing.originAt(pc)?.let { it.calls + it.line }.orEmpty()

    /**
     * The frames to show for a stop at [pc]: [full] cut at the outermost call line whose expansion starts at [pc].
     * A stop at a user breakpoint on [breakpointLine] shows down to that line instead (a breakpoint on the first
     * line of a macro body must show the body line, not the call).
     */
    fun shownFrames(full: List<SourceLine>, pc: Int, breakpointLine: SourceLine?, addressesOf: (SourceLine) -> List<Int>): List<SourceLine> {
        if (full.isEmpty()) return full
        if (breakpointLine != null) {
            val i = full.indexOf(breakpointLine)
            if (i >= 0) return full.subList(0, i + 1)
        }
        for (i in 0 until full.size - 1) {
            if (pc in addressesOf(full[i])) return full.subList(0, i + 1)
        }
        return full
    }

    enum class Kind {
        /** VICE step over (JSRs and interrupts run through), repeated while still on the same statement. */
        OVER,

        /** One instruction. */
        INTO,

        /** Inside a macro: VICE step over, repeated until the expansion is left. */
        OUT_OF_MACRO,

        /** At top level: VICE's "execute until return", one command. */
        OUT_OF_SUBROUTINE,
    }

    /**
     * Whether a step of [kind] that started at the shown frames [start] goes on after stopping where the frames
     * are [now] (full frames). Unknown code (no frames) always ends a step.
     */
    fun continues(kind: Kind, start: List<SourceLine>, now: List<SourceLine>): Boolean {
        if (start.isEmpty() || now.isEmpty()) return false
        val depth = start.size
        return when (kind) {
            // still on the same statement: same line at the shown depth, within the same expansions
            Kind.OVER -> now.size >= depth && now.subList(0, depth) == start
            // still inside the expansion the shown line belongs to
            Kind.OUT_OF_MACRO -> depth > 1 && now.size >= depth && now.subList(0, depth - 1) == start.subList(0, depth - 1)
            Kind.INTO, Kind.OUT_OF_SUBROUTINE -> false
        }
    }

    /** Steps after which a step gives up and stops wherever it is (about 20 s with VICE). */
    const val MAX_STEPS = 100_000
}
