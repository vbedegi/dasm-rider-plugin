package org.dasm.debug

import junit.framework.TestCase
import org.dasm.debug.DasmStepping.Kind
import org.dasm.run.DasmListing.SourceLine
import java.io.File

/**
 * [DasmRunControl] against a fake VICE. Event sequences are the ones VICE 3.9 sent in the probes of 2026-12-05
 * (see the class comment of [DasmRunControl]).
 *
 * Program: `$100d jsr sub` (line 4), `$1010 inc` (5), `$1013 jmp` (6), `sub: $1016 lda` (7), `$1018 sta` (8),
 * `$101e dex` (11), `$1024 dec` (15); a macro call on line 30 expands to `$1030` (body line 41), `$1031` (42),
 * `$1033` (43); `$2000` is a JAM.
 */
class DasmRunControlTest : TestCase() {
    private companion object {
        const val WATCHPOINT = 7
    }

    private val file = File("a.asm")
    private fun line(n: Int) = SourceLine(file, n)

    private val frames = mapOf(
        0x100d to listOf(line(4)), 0x1010 to listOf(line(5)), 0x1013 to listOf(line(6)),
        0x1016 to listOf(line(7)), 0x1018 to listOf(line(8)), 0x101e to listOf(line(11)), 0x1024 to listOf(line(15)),
        0x1030 to listOf(line(30), line(41)), 0x1031 to listOf(line(30), line(42)), 0x1033 to listOf(line(30), line(43)),
        0x2000 to listOf(line(50)),
    )

    private val commands = mutableListOf<String>()
    private val shown = mutableListOf<String>()
    private val scheduled = mutableListOf<() -> Unit>()

    /** Checkpoint ID → whether the IDE suspends there (false: log-only); absent: a removed breakpoint. */
    private val checkpoints = mutableMapOf(1 to true, 2 to true, 3 to false, WATCHPOINT to true)

    /** Addresses with a user breakpoint → whether the IDE suspends there. */
    private val breakpointAddresses = mutableMapOf(0x100d to true, 0x1016 to true, 0x1024 to false, 0x1033 to true)

    private val vice = object : DasmRunControl.Vice {
        override fun exit() { commands += "exit" }
        override fun run() { commands += "run" }
        override fun stepInstruction(stepOver: Boolean) { commands += if (stepOver) "step over" else "step into" }
        override fun stepOut() { commands += "until return" }
        override fun ping() { commands += "ping" }
        override fun readByte(address: Int) = if (address == 0x2000) 0x02 else 0xea
    }

    private val host = object : DasmRunControl.Host {
        override fun breakpointHit(pc: Int, checkpoint: Int?): Boolean {
            val suspend = if (checkpoint != null) checkpoints[checkpoint] else breakpointAddresses[pc]
            if (suspend == true) shown += "breakpoint $%04x".format(pc)
            return suspend == true
        }

        override fun positionReached(pc: Int, note: String?) {
            shown += "stop $%04x".format(pc) + (note?.let { " ($it)" } ?: "")
        }

        override fun hasBreakpointAt(address: Int) = address in breakpointAddresses
        override fun isWatchpoint(checkpoint: Int) = checkpoint == WATCHPOINT
        override fun message(text: String) { shown += text }
        override fun resumedByVice() { shown += "resumed by VICE" }
    }

    private val control = DasmRunControl(vice, host, { frames[it].orEmpty() }, { _, task -> scheduled += task })

    /** VICE started, autostarted, and stopped at the breakpoint on `jsr sub`. */
    private fun startAtJsr() {
        control.connected()
        control.onStopped(0xd90c)      // stopped by the first command
        control.onResumed()            // autostart
        control.onCheckpointHit(1)
        control.onStopped(0x100d)
        assertEquals(listOf("breakpoint $100d"), shown)
        assertFalse(control.running)
        shown.clear()
    }

    private fun stepFrom(pc: Int, kind: Kind) = control.step(kind, frames.getValue(pc))

    fun testStartupStopIsNotShown() {
        control.connected()
        control.onStopped(0xd90c)
        control.onResumed()
        assertEquals(emptyList<String>(), shown)
        assertTrue(control.running)
    }

    fun testResumeRunsWithAnInterruptedStepDisarmed() {
        startAtJsr()
        control.resume()
        assertEquals(listOf("run"), commands)
        assertTrue(control.running)
    }

    /** A breakpoint change while VICE runs stops it; that stop isn't shown and VICE goes on. */
    fun testBreakpointChangeWhileRunning() {
        startAtJsr()
        control.resume()
        control.changeBreakpoints { commands += "change" }
        control.onStopped(0x101e)
        assertEquals(listOf("run", "change", "exit"), commands)
        assertEquals(emptyList<String>(), shown)
        assertTrue(control.running)
    }

    /** Review #3: VICE hit a breakpoint just before the change arrived; the hit is shown, VICE stays stopped. */
    fun testHitBeforeABreakpointChangeIsShown() {
        startAtJsr()
        control.resume()
        control.changeBreakpoints { commands += "change" }
        control.onCheckpointHit(2)
        control.onStopped(0x1016)
        assertEquals(listOf("run", "change"), commands)
        assertEquals(listOf("breakpoint $1016"), shown)
        assertFalse(control.running)
    }

    /** Between the short steps of a source step a change waits for the next stop. */
    fun testBreakpointChangeDuringAShortStep() {
        startAtJsr()
        stepFrom(0x100d, Kind.OVER)
        control.changeBreakpoints { commands += "change" }
        assertEquals(listOf("step over"), commands)
        control.onStopped(0x1010)
        assertEquals(listOf("step over", "change"), commands)
        assertEquals(listOf("stop $1010"), shown)
        scheduled.forEach { it() }  // nothing left to do
        assertEquals(listOf("step over", "change"), commands)
    }

    /**
     * Review #2: stepping over a long JSR, a change interrupts it after a while; VICE stops inside the subroutine,
     * goes on (the step stays armed in VICE) and the step ends after the JSR.
     */
    fun testBreakpointChangeDuringALongStep() {
        startAtJsr()
        stepFrom(0x100d, Kind.OVER)
        control.changeBreakpoints { commands += "change" }
        scheduled.forEach { it() }
        assertEquals(listOf("step over", "change"), commands)
        control.onStopped(0x101e)     // stopped by the change
        assertEquals(listOf("step over", "change", "exit"), commands)
        assertEquals(emptyList<String>(), shown)
        control.onStopped(0x1010)     // the step ends
        assertEquals(listOf("stop $1010"), shown)
    }

    /** Review #4: a change while autostart runs stops VICE, which goes on (and autostart with it). */
    fun testBreakpointChangeDuringAutostart() {
        control.connected()
        control.onStopped(0xd90c)
        control.onResumed()
        control.changeBreakpoints { commands += "change" }
        control.onStopped(0xecfb)
        assertEquals(listOf("change", "exit"), commands)
        assertEquals(emptyList<String>(), shown)
    }

    fun testPause() {
        startAtJsr()
        control.resume()
        control.pause()
        control.onStopped(0x101e)
        assertEquals(listOf("run", "ping"), commands)
        assertEquals(listOf("stop $101e"), shown)
    }

    /** A pause and a breakpoint change give one stop: the pause. */
    fun testPauseAndBreakpointChange() {
        startAtJsr()
        control.resume()
        control.changeBreakpoints { commands += "change" }
        control.pause()
        control.onStopped(0x101e)
        assertEquals(listOf("run", "change", "ping"), commands)
        assertEquals(listOf("stop $101e"), shown)
    }

    /**
     * VICE checks the checkpoint at the address it runs from again when it stopped there without hitting it
     * (here: a step onto a breakpoint line); that hit isn't shown and the step goes on.
     */
    fun testCheckpointAtTheStartIsNotHitAgain() {
        startAtJsr()
        stepFrom(0x100d, Kind.INTO)
        control.onStopped(0x1016)           // stepped onto the breakpoint at $1016: shown as a hit
        assertEquals(listOf("breakpoint $1016"), shown)
        stepFrom(0x1016, Kind.OVER)
        control.onCheckpointHit(2)
        control.onStopped(0x1016)           // VICE's re-check
        assertEquals(listOf("step into", "step over", "exit"), commands)
        control.onStopped(0x1018)
        assertEquals(listOf("breakpoint $1016", "stop $1018"), shown)
    }

    /** After a real hit VICE doesn't check that checkpoint again, so hitting it again (a loop) is shown. */
    fun testHitAgainAfterAHitIsShown() {
        startAtJsr()
        control.resume()
        control.onCheckpointHit(1)
        control.onStopped(0x100d)
        assertEquals(listOf("run"), commands)
        assertEquals(listOf("breakpoint $100d"), shown)
    }

    /** Review #8: a log-only breakpoint hit inside a JSR being stepped over; the step goes on. */
    fun testLogOnlyHitDuringAStep() {
        startAtJsr()
        stepFrom(0x100d, Kind.OVER)
        control.onCheckpointHit(3)
        control.onStopped(0x1024)
        assertEquals(listOf("step over", "exit"), commands)
        control.onStopped(0x1010)
        assertEquals(listOf("stop $1010"), shown)
    }

    fun testLogOnlyOrRemovedBreakpointWhileRunning() {
        startAtJsr()
        control.resume()
        control.onCheckpointHit(3)
        control.onStopped(0x1024)
        control.onCheckpointHit(99)
        control.onStopped(0x1024)
        assertEquals(listOf("run", "exit", "exit"), commands)
        assertEquals(emptyList<String>(), shown)
    }

    /** Stepping over a macro call stops at a breakpoint inside the expansion (VICE reports no hit there). */
    fun testStepOverStopsAtABreakpointOnTheWay() {
        startAtJsr()
        control.resume()
        control.pause()
        control.onStopped(0x1030)
        shown.clear()
        control.step(Kind.OVER, listOf(line(30)))
        control.onStopped(0x1031)
        control.onStopped(0x1033)
        assertEquals(listOf("run", "ping", "step over", "step over"), commands)
        assertEquals(listOf("breakpoint $1033"), shown)
    }

    /** Review #6: a JAM is a plain stop at the JAM instruction; a step that doesn't move ends there with a note. */
    fun testStepIntoAJam() {
        startAtJsr()
        control.resume()
        control.pause()
        control.onStopped(0x2000)
        shown.clear()
        stepFrom(0x2000, Kind.OVER)
        control.onStopped(0x2000)
        assertEquals(listOf("stop $2000 (CPU JAM at $2000)"), shown)
    }

    fun testUnexplainedStopWhileRunning() {
        startAtJsr()
        control.resume()
        control.onStopped(0x2000)
        control.resume()
        control.onStopped(0x1018)            // e.g. VICE's own monitor opened
        assertEquals(listOf("stop $2000 (CPU JAM at $2000)", "stop $1018"), shown)
    }

    fun testVicesOwnResumeIsReported() {
        startAtJsr()
        control.onResumed()
        assertEquals(listOf("resumed by VICE"), shown)
        assertTrue(control.running)
        control.onResumed()                   // ours or repeated: no second report
        assertEquals(1, shown.size)
    }

    /**
     * A watchpoint stops after the accessing instruction, which in a loop can be the address the run started from
     * (here: stopped at `$1016` by a step, the loop writes just before it); that is a real hit.
     */
    fun testWatchpointHitAtTheStartAddressIsShown() {
        startAtJsr()
        stepFrom(0x100d, Kind.INTO)
        control.onStopped(0x1016)
        shown.clear()
        control.resume()
        control.onCheckpointHit(WATCHPOINT)
        control.onStopped(0x1016)
        assertEquals(listOf("step into", "run"), commands)
        assertEquals(listOf("breakpoint $1016"), shown)
    }

    /** A failing command leaves the control stopped, so the IDE can show the stop again. */
    fun testFailedCommandLeavesViceStopped() {
        val failing = DasmRunControl(object : DasmRunControl.Vice by vice {
            override fun run() = throw java.io.IOException("lost")
        }, host, { frames[it].orEmpty() }, { _, _ -> })
        failing.connected()
        failing.onStopped(0)
        failing.onCheckpointHit(1)
        failing.onStopped(0x100d)
        assertTrue(runCatching { failing.resume() }.isFailure)
        assertFalse(failing.running)
        assertEquals(0x100d, failing.stopPc)
    }
}
