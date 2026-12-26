package org.dasm.debug

import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.ui.RunnerLayoutUi
import com.intellij.execution.ui.layout.PlaceInGrid
import com.intellij.icons.AllIcons
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.execution.ui.ExecutionConsole
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.xdebugger.XDebugProcess
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XExpression
import com.intellij.xdebugger.XSourcePosition
import com.intellij.xdebugger.breakpoints.XBreakpoint
import com.intellij.xdebugger.breakpoints.XBreakpointHandler
import com.intellij.xdebugger.breakpoints.XBreakpointProperties
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.intellij.xdebugger.evaluation.EvaluationMode
import com.intellij.xdebugger.evaluation.XDebuggerEditorsProvider
import com.intellij.xdebugger.frame.XSuspendContext
import com.intellij.xdebugger.ui.XDebugTabLayouter
import org.dasm.debug.memory.DasmMemorySettings
import org.dasm.debug.memory.DasmMemorySource
import org.dasm.debug.memory.DasmMemoryView
import org.dasm.debug.DasmStepping.Kind
import org.dasm.debug.vice.ViceEvent
import org.dasm.debug.vice.ViceMonitorClient
import org.dasm.debug.vice.ViceMonitorException
import org.dasm.run.DasmListing
import org.dasm.run.DasmListing.SourceLine
import org.dasm.run.DasmLineBreakpointType
import org.dasm.run.DasmOutputs
import org.dasm.run.DasmRunConfiguration
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

private typealias DasmBreakpoint = XLineBreakpoint<XBreakpointProperties<*>>

/**
 * Debugs a dasm program in VICE through its binary monitor.
 *
 * After the build: parse the listing, start VICE with `-binarymonitor`, connect, set a checkpoint for every address
 * of every enabled gutter breakpoint, then autostart the program. Stops are mapped back to source lines through the
 * listing ([DasmStepping] for frames and stepping rules).
 *
 * Threading: everything that talks to VICE or changes the state below runs on one sequential executor
 * ([exec]); VICE's events are queued onto it too, so stops and commands are handled in order. When VICE runs
 * and why it stopped is decided by [DasmRunControl].
 */
class DasmDebugProcess(
    session: XDebugSession,
    private val handler: DasmDebugProcessHandler,
    private val console: ExecutionConsole,
    private val configuration: DasmRunConfiguration,
) : XDebugProcess(session) {
    private val executor = Executors.newSingleThreadScheduledExecutor { Thread(it, "dasm debugger").apply { isDaemon = true } }

    // ---- state, touched only on the executor
    private var client: ViceMonitorClient? = null
    private var listing: DasmListing? = null
    @Volatile private var symbols: DasmSymbols? = null

    /** VICE's memory banks by name (cpu, ram, rom, io, …), read after connecting. */
    @Volatile private var bankIds: Map<String, Int> = emptyMap()
    private val checkpointsOf = mutableMapOf<DasmBreakpoint, List<Int>>()
    private val breakpointOf = mutableMapOf<Int, DasmBreakpoint>()
    private val breakpointAt = mutableMapOf<Int, DasmBreakpoint>() // address → breakpoint
    private val runToCheckpoints = mutableListOf<Int>()
    private val watchCheckpointsOf = mutableMapOf<DasmWatchpoint, List<Int>>()
    private val watchpointOf = mutableMapOf<Int, DasmWatchpoint>()

    /** The frames shown at the current stop, outermost first, and its PC. */
    private var shown: List<SourceLine> = emptyList()
    @Volatile private var shownPc = -1

    /** The Memory tab. */
    private val memoryView = DasmMemoryView(object : DasmMemorySource {
        override fun read(start: Int, end: Int, bank: String, callback: (Result<ByteArray>) -> Unit) {
            val id = bankIds[bank] ?: bankIds["default"].takeIf { bank == "cpu" }
            if (id == null) return callback(Result.failure(IllegalStateException("VICE has no memory bank '$bank'")))
            readMemoryAsync(start, end, id, callback)
        }

        override fun address(expression: String): Int = DasmWatch.parse(expression) { symbols?.resolve(it, shownPc) }.address

        override fun addWatchpoint(start: Int, length: Int, access: DasmAccess) {
            DasmWatchpointType.add(session.project, if (length == 1) "$%04x".format(start) else "$%04x,%d".format(start, length), access)
        }
    }, DasmMemorySettings.getInstance(session.project).state)

    private val control = DasmRunControl(
        object : DasmRunControl.Vice {
            override fun exit() = vice().resume()
            override fun run() = vice().stepInstructions(0, stepOver = false)
            override fun stepInstruction(stepOver: Boolean) = vice().stepInstructions(1, stepOver)
            override fun stepOut() = vice().stepOut()
            override fun ping() = vice().ping()
            override fun readByte(address: Int) = vice().readMemory(address, address)[0].toInt() and 0xff
        },
        object : DasmRunControl.Host {
            override fun breakpointHit(pc: Int, checkpoint: Int?): Boolean {
                checkpoint?.let { watchpointOf[it] }?.let { return report(pc, it, null) }
                val bp = if (checkpoint != null) breakpointOf[checkpoint] else breakpointAt[pc]
                if (bp != null) return report(pc, bp, null)
                if (checkpoint == null || checkpoint !in runToCheckpoints) return false // a removed breakpoint
                report(pc, null, null)
                return true
            }

            override fun positionReached(pc: Int, note: String?) {
                report(pc, null, note)
            }

            override fun hasBreakpointAt(address: Int) = address in breakpointAt

            override fun isWatchpoint(checkpoint: Int) = checkpoint in watchpointOf

            override fun message(text: String) = handler.print("$text\n")

            override fun resumedByVice() {
                session.sessionResumed()
                memoryView.running()
            }
        },
        { pc -> listing?.let { DasmStepping.fullFrames(it, pc) }.orEmpty() },
        { delayMs, task -> schedule(delayMs, task) },
    )

    private fun vice(): ViceMonitorClient = client ?: throw ViceMonitorException("Not connected to VICE")

    private val breakpointHandler = object : XBreakpointHandler<DasmBreakpoint>(DasmLineBreakpointType::class.java) {
        override fun registerBreakpoint(breakpoint: DasmBreakpoint) {
            exec { addBreakpoint(breakpoint) }
        }

        override fun unregisterBreakpoint(breakpoint: DasmBreakpoint, temporary: Boolean) {
            exec { removeBreakpoint(breakpoint) }
        }
    }

    private val watchpointHandler = object : XBreakpointHandler<DasmWatchpoint>(DasmWatchpointType::class.java) {
        override fun registerBreakpoint(breakpoint: DasmWatchpoint) {
            exec { addWatchpoint(breakpoint) }
        }

        override fun unregisterBreakpoint(breakpoint: DasmWatchpoint, temporary: Boolean) {
            exec { removeWatchpoint(breakpoint) }
        }
    }

    init {
        handler.onBuildFinished = { exec { start() } }
    }

    override fun sessionInitialized() {
        if (!handler.isStartNotified) handler.startNotify()
    }

    override fun getBreakpointHandlers(): Array<XBreakpointHandler<*>> = arrayOf(breakpointHandler, watchpointHandler)

    override fun getEditorsProvider(): XDebuggerEditorsProvider = PlainEditorsProvider

    override fun doGetProcessHandler(): ProcessHandler = handler

    override fun createConsole(): ExecutionConsole = console

    override fun createTabLayouter(): XDebugTabLayouter = object : XDebugTabLayouter() {
        override fun registerAdditionalContent(ui: RunnerLayoutUi) {
            val content = ui.createContent("DasmMemory", memoryView, "Memory", AllIcons.Debugger.Db_array, null)
            content.isCloseable = false
            ui.addContent(content, 0, PlaceInGrid.right, false)
        }
    }

    // ---------------------------------------------------------------- start

    private fun start() {
        try {
            startVice()
        } catch (e: Exception) {
            LOG.warn(e)
            fail("Debugger could not start: ${e.message ?: e}")
        }
    }

    private fun startVice() {
        val main = File(configuration.mainFile)
        val outputs = DasmOutputs.forMain(main)
        val workDir = configuration.workingDirectory.takeIf { it.isNotBlank() }?.let(::File) ?: main.absoluteFile.parentFile
        listing = DasmListing.parse(outputs.listing.readText(Charsets.ISO_8859_1), workDir)
        symbols = outputs.symbols.takeIf { it.isFile }?.let { DasmSymbols.parse(it.readText(Charsets.ISO_8859_1)) }

        val port = ServerSocket(0).use { it.localPort }
        val vice = try {
            handler.startVice(port)
        } catch (e: Exception) {
            fail("Could not start VICE: ${e.message}")
            return
        }
        val c = try {
            ViceMonitorClient.connect(port, 20_000, { vice.isAlive }, onEvent = { e -> exec { onEvent(e) } }, onDisconnect = {
                if (!handler.isProcessTerminating && !handler.isProcessTerminated) handler.print("Connection to VICE closed.\n")
            })
        } catch (e: ViceMonitorException) {
            fail("${e.message}")
            return
        }
        client = c
        // VICE is running when we connect; the first command stops it, autostart resumes it.
        control.connected()
        c.registerNames
        bankIds = c.banks()
        checkpointsOf.keys.toList().forEach { setCheckpoints(it) }
        watchCheckpointsOf.keys.toList().forEach { setWatchCheckpoint(it) }
        c.autostart(outputs.program.absolutePath)
        handler.print("Program autostarted in VICE; ${checkpointsOf.values.sumOf { it.size }} breakpoint address(es) set.\n")
    }

    private fun fail(message: String) {
        handler.print("$message\n", ProcessOutputTypes.STDERR)
        handler.destroyProcess()
    }

    // ---------------------------------------------------------------- breakpoints

    private fun addBreakpoint(bp: DasmBreakpoint) {
        checkpointsOf[bp] = emptyList()
        if (client != null) control.changeBreakpoints { if (bp in checkpointsOf) setCheckpoints(bp) }
    }

    private fun removeBreakpoint(bp: DasmBreakpoint) {
        val ids = checkpointsOf.remove(bp).orEmpty()
        ids.forEach { breakpointOf.remove(it) }
        breakpointAt.values.removeIf { it == bp }
        val c = client ?: return
        if (ids.isNotEmpty()) control.changeBreakpoints { ids.forEach { c.deleteCheckpoint(it) } }
    }

    /** Sets VICE checkpoints for [bp] (one per address); marks lines without code in this build as invalid. */
    private fun setCheckpoints(bp: DasmBreakpoint) {
        val c = client ?: return
        val l = listing ?: return
        val file = bp.sourcePosition?.file ?: return
        val addresses = l.addressesOf(File(file.path), bp.line + 1)
        if (addresses.isEmpty()) {
            session.setBreakpointInvalid(bp, "No code at this line in this build")
            return
        }
        val ids = addresses.map { c.setCheckpoint(it).id }
        ids.forEach { breakpointOf[it] = bp }
        addresses.forEach { breakpointAt.putIfAbsent(it, bp) }
        checkpointsOf[bp] = ids
        session.setBreakpointVerified(bp)
    }

    private fun addWatchpoint(wp: DasmWatchpoint) {
        watchCheckpointsOf[wp] = emptyList()
        if (client != null) control.changeBreakpoints { if (wp in watchCheckpointsOf) setWatchCheckpoint(wp) }
    }

    private fun removeWatchpoint(wp: DasmWatchpoint) {
        val ids = watchCheckpointsOf.remove(wp).orEmpty()
        ids.forEach { watchpointOf.remove(it) }
        val c = client ?: return
        if (ids.isNotEmpty()) control.changeBreakpoints { ids.forEach { c.deleteCheckpoint(it) } }
    }

    /** A VICE store / load checkpoint for [wp]'s range; an expression that doesn't resolve is reported in the console. */
    private fun setWatchCheckpoint(wp: DasmWatchpoint) {
        val c = client ?: return
        val watch = try {
            DasmWatch.parse(wp.properties.expression) { symbols?.resolve(it, 0) }
        } catch (e: IllegalArgumentException) {
            // (the platform marks only line breakpoints invalid)
            handler.print("Watchpoint ${DasmWatchpointType.describe(wp.properties)} not set: ${e.message}\n", ProcessOutputTypes.STDERR)
            return
        }
        val start = watch.address
        val end = minOf(start + (watch.length ?: 1) - 1, 0xffff)
        val id = c.setCheckpoint(start, end, operation = wp.properties.access.operation).id
        watchpointOf[id] = wp
        watchCheckpointsOf[wp] = listOf(id)
    }

    // ---------------------------------------------------------------- events and stops

    private fun onEvent(e: ViceEvent) {
        when (e) {
            is ViceEvent.CheckpointHit -> control.onCheckpointHit(e.checkpoint.id)
            is ViceEvent.Stopped -> control.onStopped(e.pc)
            is ViceEvent.Resumed -> control.onResumed()
            // Not seen with VICE 3.9 (a JAM comes as a plain stop, see DasmRunControl); kept as a hint.
            is ViceEvent.Jam -> handler.print("CPU JAM at $%04x\n".format(e.pc), ProcessOutputTypes.STDERR)
            else -> {}
        }
    }

    /**
     * Shows the stop at [pc] in the IDE; [hit] is the user breakpoint that caused it, if any. Returns whether the
     * IDE suspended (false for a log-only breakpoint). If building the view fails, a bare stop is still shown so
     * the session doesn't hang.
     */
    private fun report(pc: Int, hit: XBreakpoint<*>?, note: String?, frames: List<SourceLine>? = null): Boolean {
        note?.let { handler.print("$it\n", ProcessOutputTypes.STDERR) }
        val context = try {
            suspendContext(pc, hit, frames)
        } catch (e: Exception) {
            LOG.warn(e)
            handler.print("Debugger error at $%04x: $e\n".format(pc), ProcessOutputTypes.STDERR)
            shown = emptyList()
            shownPc = pc
            DasmSuspendContext(listOf(DasmFrameInfo(null, pc, "error")), DasmMachineState.EMPTY, DasmEvaluator(symbols, pc, ::readMemoryAsync))
        }
        if (hit != null && !session.breakpointReached(hit, null, context)) return false
        if (hit == null) session.positionReached(context)
        deleteRunToCheckpoints()
        memoryView.stopped()
        return true
    }

    private fun suspendContext(pc: Int, hit: XBreakpoint<*>?, frames: List<SourceLine>?): DasmSuspendContext {
        val c = vice()
        val l = listing ?: throw IllegalStateException("No listing")
        val lineHit = hit as? XLineBreakpoint<*>
        val breakpointLine = lineHit?.sourcePosition?.file?.let { SourceLine(File(it.path).canonicalFile, lineHit.line + 1) }
        shown = frames ?: DasmStepping.shownFrames(DasmStepping.fullFrames(l, pc), pc, breakpointLine) { l.addressesOf(it.file, it.line) }
        shownPc = pc
        val state = DasmMachineState.read(c)
        @Suppress("UNCHECKED_CAST") // checked through the type: `as? DasmWatchpoint` alone would match any breakpoint
        val watchpoint = hit?.takeIf { it.type is DasmWatchpointType } as DasmWatchpoint?
        val accessor = watchpoint?.let { accessorFrame(c, l, pc, it) }.orEmpty()
        val infos = shown.reversed().mapIndexed { i, line ->
            DasmFrameInfo(position(line), pc, if (i == 0) (if (accessor.isNotEmpty()) "next instruction" else null) else "macro call")
        }.ifEmpty { listOf(DasmFrameInfo(null, pc, if (accessor.isNotEmpty()) "next instruction" else null)) }
        val inline = DasmInlineContext(shown.lastOrNull()?.let(::position)) { name -> symbols?.resolve(name, pc) }
        return DasmSuspendContext(accessor + infos + callerFrames(c, l, state), state, DasmEvaluator(symbols, pc, ::readMemoryAsync), inline)
    }

    /**
     * For a watchpoint stop: the instruction that did the access, ending right before [pc] (VICE stops after it), as
     * a frame on top; also names it in the console. Empty if it can't be found (stack pushes, code outside the
     * listing).
     */
    private fun accessorFrame(c: ViceMonitorClient, l: DasmListing, pc: Int, wp: DasmWatchpoint): List<DasmFrameInfo> {
        val what = DasmWatchpointType.describe(wp.properties)
        val start = maxOf(pc - 3, 0)
        val before = ByteArray(3 - (pc - start)) + c.readMemory(start, maxOf(pc - 1, start))
        val at = DasmAccessors.accessor(pc, before) { l.originAt(it) != null }
        val line = at?.let { l.originAt(it)?.line }
        if (at == null || line == null) {
            handler.print("Watchpoint $what hit; stopped at $%04x (the accessing instruction is not in the listing).\n".format(pc))
            return emptyList()
        }
        handler.print("Watchpoint $what hit by ${line.file.name}:${line.line} ($%04x).\n".format(at))
        return listOf(DasmFrameInfo(position(line), at, "accessed $what"))
    }

    private fun deleteRunToCheckpoints() {
        val c = client ?: return
        val ids = runToCheckpoints.toList()
        runToCheckpoints.clear()
        ids.forEach { runCatching { c.deleteCheckpoint(it) } }
    }

    /** Frames for the callers guessed from the stack ([DasmCallStack]), each with its macro call lines. */
    private fun callerFrames(c: ViceMonitorClient, l: DasmListing, state: DasmMachineState): List<DasmFrameInfo> {
        val sp = state.registers["SP"] ?: return emptyList()
        val callers = DasmCallStack.guess(state.stack, sp, { l.originAt(it) != null }) { c.readMemory(it, it)[0].toInt() and 0xff }
        return callers.flatMap { caller ->
            val note = if (caller.kind == DasmCallStack.Kind.JSR) "called from here, guessed from the stack" else "interrupted here, guessed from the stack"
            val lines = DasmStepping.shownFrames(DasmStepping.fullFrames(l, caller.address), caller.address, null) { l.addressesOf(it.file, it.line) }
            lines.reversed().mapIndexed { i, line -> DasmFrameInfo(position(line), caller.address, if (i == 0) note else "macro call") }
                .ifEmpty { listOf(DasmFrameInfo(null, caller.address, note)) }
        }
    }

    /** Memory for watches and the Memory tab, read on the debugger's thread while VICE is stopped. */
    private fun readMemoryAsync(start: Int, end: Int, callback: (Result<ByteArray>) -> Unit) = readMemoryAsync(start, end, 0, callback)

    private fun readMemoryAsync(start: Int, end: Int, bank: Int, callback: (Result<ByteArray>) -> Unit) {
        val queued = exec {
            val c = client
            callback(
                when {
                    c == null -> Result.failure(IllegalStateException("Not connected to VICE"))
                    control.running -> Result.failure(IllegalStateException("The program is running"))
                    else -> runCatching { c.readMemory(start, end, bank) }
                },
            )
        }
        if (!queued) callback(Result.failure(IllegalStateException("The debugger has stopped")))
    }

    private fun position(line: SourceLine): XSourcePosition? {
        val fs = LocalFileSystem.getInstance()
        val file = fs.findFileByIoFile(line.file) ?: fs.refreshAndFindFileByIoFile(line.file) ?: return null
        return com.intellij.xdebugger.XDebuggerUtil.getInstance().createPosition(file, line.line - 1)
    }

    // ---------------------------------------------------------------- commands from the IDE

    override fun resume(context: XSuspendContext?) {
        exec { control.resume(); ran() }
    }

    override fun startStepOver(context: XSuspendContext?) {
        exec { control.step(Kind.OVER, shown); ran() }
    }

    /** After a command that may have made VICE run: the Memory tab keeps the last stop's data. */
    private fun ran() {
        if (control.running) memoryView.running()
    }

    override fun startStepInto(context: XSuspendContext?) {
        exec {
            val l = listing ?: return@exec
            val full = DasmStepping.fullFrames(l, shownPc)
            if (!control.running && shown.isNotEmpty() && shown.size < full.size) {
                // At the start of a macro call: enter the expansion without running anything.
                report(shownPc, null, null, full.subList(0, shown.size + 1))
            } else {
                control.step(Kind.INTO, shown)
                ran()
            }
        }
    }

    override fun startStepOut(context: XSuspendContext?) {
        exec { control.step(if (shown.size > 1) Kind.OUT_OF_MACRO else Kind.OUT_OF_SUBROUTINE, shown); ran() }
    }

    override fun runToPosition(position: XSourcePosition, context: XSuspendContext?) {
        exec {
            val c = client ?: return@exec
            if (control.running) return@exec
            val addresses = listing?.addressesOf(File(position.file.path), position.line + 1).orEmpty()
            if (addresses.isEmpty()) {
                handler.print("No code at ${position.file.name}:${position.line + 1} in this build.\n")
                report(shownPc, null, null, shown)
                return@exec
            }
            // Normal checkpoints, deleted at the next stop (a temporary one would make VICE resume by itself).
            addresses.forEach { runToCheckpoints += c.setCheckpoint(it).id }
            control.resume()
            ran()
        }
    }

    override fun startPausing() {
        exec { control.pause() }
    }

    override fun stop() {
        exec {
            try {
                client?.quit()
            } catch (_: Exception) {
            }
            client?.close()
            client = null
        }
        executor.shutdown()
    }

    /**
     * Runs [block] on the debugger's executor; returns false if the debugger has stopped. Failures go to the
     * console; if one leaves the IDE waiting for a stop that won't come, the last stop is shown again.
     */
    private fun exec(block: () -> Unit): Boolean = try {
        executor.execute { runTask(block) }
        true
    } catch (_: RejectedExecutionException) {
        false
    }

    private fun schedule(delayMs: Long, block: () -> Unit) {
        try {
            executor.schedule({ runTask(block) }, delayMs, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun runTask(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            if (e is ViceMonitorException) handler.print("VICE: ${e.message}\n", ProcessOutputTypes.STDERR)
            else {
                LOG.warn(e)
                handler.print("Debugger error: $e\n", ProcessOutputTypes.STDERR)
            }
            if (client != null && !control.running && !session.isSuspended) {
                try {
                    report(control.stopPc, null, null)
                } catch (e2: Exception) {
                    LOG.warn(e2)
                }
            }
        }
    }

    companion object {
        private val LOG = logger<DasmDebugProcess>()
    }
}

/** Watches and Evaluate aren't supported yet; a plain-text editor keeps the platform happy. */
private object PlainEditorsProvider : XDebuggerEditorsProvider() {
    override fun getFileType(): FileType = PlainTextFileType.INSTANCE

    override fun createDocument(project: Project, expression: XExpression, sourcePosition: XSourcePosition?, mode: EvaluationMode): Document =
        EditorFactory.getInstance().createDocument(expression.expression)
}
