package org.dasm.debug

import org.dasm.debug.DasmStepping.Kind
import org.dasm.run.DasmListing.SourceLine

/**
 * When VICE runs and why it stopped: the run/stop logic between the IDE and VICE's binary monitor, kept apart
 * from the IDE so it can be tested against a fake VICE. Not thread-safe: call everything (the IDE's commands and
 * VICE's events, in the order they arrive) from one thread.
 *
 * VICE behaviour this relies on (probed with VICE 3.9 GTK, xplus4, 2026-12-05):
 * - A command sent while VICE runs stops it: Stopped comes before the command's answer. VICE then stays stopped
 *   until exit / advance / execute-until-return, also while autostart is still loading.
 * - exit, advance and execute-until-return answer, then send Resumed. A stop sends Stopped, after CheckpointHit
 *   if a checkpoint caused it.
 * - A step (advance with step over, execute until return) interrupted by a checkpoint hit or a command stays
 *   armed: after exit, VICE stops again where the step would have ended, without a hit. "Advance 0 instructions"
 *   runs with the step disarmed.
 * - Stepping onto a checkpoint's address reports no hit. Running on from an address with a checkpoint, when the
 *   stop there wasn't that checkpoint's hit, hits it at once (before executing anything); exit then carries on
 *   with the interrupted command.
 * - A store / load checkpoint (watchpoint) stops after the accessing instruction.
 * - A CPU JAM is a plain Stopped at the JAM instruction (no Jam event), whatever `-jamaction` says.
 */
class DasmRunControl(
    private val vice: Vice,
    private val host: Host,
    /** Full source frames for an address ([DasmStepping.fullFrames]). */
    private val frames: (Int) -> List<SourceLine>,
    /** Runs a task later on the same thread. */
    private val schedule: (delayMs: Long, task: () -> Unit) -> Unit,
) {
    /** The VICE commands used here. */
    interface Vice {
        /** Leaves the monitor; an interrupted step goes on. */
        fun exit()

        /** Runs freely, with any interrupted step disarmed. */
        fun run()

        fun stepInstruction(stepOver: Boolean)

        fun stepOut()

        fun ping()

        fun readByte(address: Int): Int
    }

    interface Host {
        /**
         * A user breakpoint stopped the program at [pc]: the one whose VICE [checkpoint] was hit, or (null) the one
         * at [pc]. Returns whether the IDE suspended; false (log-only breakpoint, a removed breakpoint's
         * checkpoint, no breakpoint there) lets the run go on.
         */
        fun breakpointHit(pc: Int, checkpoint: Int?): Boolean

        /** A stop to show (end of a step, pause, unexplained); [note] says why if unusual. */
        fun positionReached(pc: Int, note: String?)

        /** A user breakpoint has a checkpoint at [address]. */
        fun hasBreakpointAt(address: Int): Boolean

        /** [checkpoint] watches memory accesses (not execution). */
        fun isWatchpoint(checkpoint: Int): Boolean

        fun message(text: String)

        /** VICE resumed without being asked (autostart, VICE's own monitor). */
        fun resumedByVice()
    }

    /** VICE executes, as far as the events handled so far tell. */
    var running = false
        private set

    /** Where VICE stopped last. */
    var stopPc = -1
        private set

    private var startupStop = false
    private var ownStop = false
    private var pauseRequested = false
    private var lastHit: Int? = null

    // VICE re-checks a checkpoint at the address it runs from (unless it stopped there for that checkpoint)
    private var stopWasHit = false
    private var runFromPc = -1
    private var runFromHit = false
    private var firstStop = false

    private class Step(val kind: Kind, val start: List<SourceLine>, val id: Int, var lastPc: Int) {
        var count = 0
    }

    private var step: Step? = null
    private var stepIds = 0
    private val deferred = mutableListOf<() -> Unit>()

    // ---------------------------------------------------------------- the IDE's commands

    /** Connected to a running VICE: the first command stops it; autostart resumes it. */
    fun connected() {
        running = true
        startupStop = true
    }

    fun resume() {
        if (running) return
        startRun { vice.run() }
    }

    /** Starts a step of [kind] from the shown frames [start]. */
    fun step(kind: Kind, start: List<SourceLine>) {
        if (running) return
        step = Step(kind, start, ++stepIds, stopPc)
        startRun {
            when (kind) {
                Kind.INTO -> vice.stepInstruction(stepOver = false)
                Kind.OUT_OF_SUBROUTINE -> vice.stepOut()
                Kind.OVER, Kind.OUT_OF_MACRO -> vice.stepInstruction(stepOver = true)
            }
        }
    }

    fun pause() {
        if (!running) return
        pauseRequested = true
        vice.ping()
    }

    /**
     * Runs [change] (commands that set or delete checkpoints) as soon as that is safe: at once if VICE is stopped;
     * at once too while it runs freely (the command stops VICE, which goes on when that stop arrives); during a
     * step, at the step's next stop, or after [LONG_STEP_MS] by interrupting it (VICE keeps the step armed).
     * Not sent between the short steps of a source step: a step ending just as the command arrives would look
     * like a stop caused by the command, and the step would be lost.
     */
    fun changeBreakpoints(change: () -> Unit) {
        val s = step
        when {
            !running -> change()
            s == null -> {
                ownStop = true
                change()
            }
            else -> {
                deferred += change
                schedule(LONG_STEP_MS) {
                    // no stop for that long: VICE is inside one long command (a JSR stepped over, until return)
                    if (running && step?.id == s.id && deferred.isNotEmpty()) {
                        ownStop = true
                        runDeferred()
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- VICE's events

    fun onCheckpointHit(id: Int) {
        lastHit = id
    }

    fun onResumed() {
        if (running) return
        running = true
        host.resumedByVice()
    }

    fun onStopped(pc: Int) {
        val hit = lastHit
        lastHit = null
        if (startupStop) {
            startupStop = false
            return
        }
        running = false
        val first = firstStop
        firstStop = false
        if (ownStop) {
            ownStop = false
            // Stopped by our own command: carry on, unless something real stopped VICE first.
            if (hit == null && !pauseRequested) {
                runDeferred()
                carryOn()
                return
            }
        }
        if (hit != null && first && pc == runFromPc && !runFromHit && !host.isWatchpoint(hit)) {
            // VICE re-checked the exec checkpoint at the address it ran from: not a new hit. (A watchpoint stops
            // after the accessing instruction, which can be the start address in a loop.)
            carryOn()
            return
        }
        stopPc = pc
        stopWasHit = hit != null
        runDeferred()
        val s = step
        val paused = pauseRequested
        pauseRequested = false
        when {
            paused -> {
                step = null
                host.positionReached(pc, jamNote(pc))
            }
            hit != null -> if (host.breakpointHit(pc, hit)) step = null else carryOn()
            s != null -> landed(s, pc)
            // not asked for: a CPU JAM, or VICE's own monitor
            else -> host.positionReached(pc, jamNote(pc))
        }
    }

    /** A short step of [s] ended at [pc] (no hit, no pause). */
    private fun landed(s: Step, pc: Int) {
        if (pc == s.lastPc) {
            jamNote(pc)?.let { note ->
                step = null
                return host.positionReached(pc, note)
            }
        }
        s.lastPc = pc
        val goesOn = DasmStepping.continues(s.kind, s.start, frames(pc)) && ++s.count < DasmStepping.MAX_STEPS
        // A user breakpoint on the way: stepping onto a checkpoint reports no hit.
        if (host.hasBreakpointAt(pc) && host.breakpointHit(pc, null)) {
            step = null
            return
        }
        if (goesOn) return startRun { vice.stepInstruction(stepOver = true) }
        if (s.count >= DasmStepping.MAX_STEPS) host.message("Step gave up after ${DasmStepping.MAX_STEPS} instructions.")
        step = null
        host.positionReached(pc, jamNote(pc))
    }

    // ---------------------------------------------------------------- helpers

    /** Sends a command that makes VICE execute, from the current stop. */
    private fun startRun(command: () -> Unit) {
        runFromPc = stopPc
        runFromHit = stopWasHit
        firstStop = true
        send(command)
    }

    /** Lets VICE go on with what it was doing (exit). */
    private fun carryOn() = send { vice.exit() }

    private fun send(command: () -> Unit) {
        running = true
        try {
            command()
        } catch (e: Exception) {
            running = false
            step = null
            firstStop = false
            throw e
        }
    }

    private fun runDeferred() {
        val changes = deferred.toList()
        deferred.clear()
        changes.forEach { it() }
    }

    private fun jamNote(pc: Int): String? =
        if (vice.readByte(pc) in JAM_OPCODES) "CPU JAM at $%04x".format(pc) else null

    companion object {
        /** A step without a stop for this long is one long VICE command; breakpoint changes then interrupt it. */
        const val LONG_STEP_MS = 100L

        private val JAM_OPCODES = setOf(0x02, 0x12, 0x22, 0x32, 0x42, 0x52, 0x62, 0x72, 0x92, 0xb2, 0xd2, 0xf2)
    }
}
