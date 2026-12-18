package org.dasm.debug

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.KillableColoredProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.util.execution.ParametersListUtil
import org.dasm.run.DasmEmulator
import org.dasm.run.DasmEmulatorLaunch
import org.dasm.run.DasmOutputs
import org.dasm.run.DasmRunConfiguration
import org.dasm.run.DasmSettings
import org.dasm.run.EmulatorProcesses
import java.io.File
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * The debug session's process: runs the dasm build (its output goes to the console), then VICE ([startVice]).
 * The session ends when the build fails, when VICE exits, or when the user stops it (VICE is closed then).
 */
class DasmDebugProcessHandler(
    private val build: GeneralCommandLine,
    private val configuration: DasmRunConfiguration,
) : ProcessHandler() {
    /** Called once after a successful build (on a pooled thread). */
    @Volatile
    var onBuildFinished: () -> Unit = {}

    @Volatile
    private var buildHandler: ProcessHandler? = null

    @Volatile
    private var vice: Process? = null

    fun print(text: String, type: Key<*> = ProcessOutputTypes.SYSTEM) = notifyTextAvailable(text, type)

    override fun startNotify() {
        super.startNotify()
        val handler = KillableColoredProcessHandler(build)
        buildHandler = handler
        handler.addProcessListener(object : ProcessListener {
            override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                if (outputType != ProcessOutputTypes.SYSTEM) notifyTextAvailable(event.text, outputType)
            }

            override fun processTerminated(event: ProcessEvent) {
                val outputs = DasmOutputs.forMain(File(configuration.mainFile))
                LocalFileSystem.getInstance().refreshIoFiles(listOf(outputs.program, outputs.listing, outputs.symbols), true, false) { org.dasm.cycles.DasmBuild.built(configuration.project) }
                if (isProcessTerminating || isProcessTerminated) return
                if (event.exitCode != 0) {
                    print("\nBuild failed (exit code ${event.exitCode}); VICE not started.\n", ProcessOutputTypes.STDERR)
                    notifyProcessTerminated(event.exitCode)
                } else {
                    onBuildFinished()
                }
            }
        })
        print(build.commandLineString + "\n")
        handler.startNotify()
    }

    /**
     * Starts VICE with its binary monitor on [port] (no autostart: the debugger sets the breakpoints first and
     * autostarts the program through the monitor). VICE's output goes to a log file, as for Run.
     * When VICE exits, the session ends.
     */
    fun startVice(port: Int): Process {
        val settings = DasmSettings.getInstance().state
        val useConfigured = configuration.emulator == DasmEmulator.VICE
        val (exe, problem) = DasmEmulatorLaunch.resolveExecutable(if (useConfigured) configuration.emulatorPath else "", settings.vicePath, "VICE")
        if (exe == null) throw ExecutionException(problem)
        val args = if (useConfigured) ParametersListUtil.parse(configuration.emulatorArgs) else emptyList()
        // Labels and the configuration's monitor commands for VICE's own monitor, as for Run; the IDE's
        // breakpoints go through the binary monitor instead. Checked with VICE 3.9 GTK: both work together.
        val main = File(configuration.mainFile)
        val viceFiles = DasmEmulatorLaunch.writeViceFiles(main, configuration.monitorCommands)
        val commandLine = GeneralCommandLine(listOf(exe) + DasmEmulatorLaunch.VICE_FAST_AUTOSTART + args + listOf(
            "-moncommands", viceFiles.commands.absolutePath,
            "-binarymonitor", "-binarymonitoraddress", "ip4://127.0.0.1:$port",
        )).withWorkDirectory(main.absoluteFile.parentFile)
        val log = EmulatorProcesses.logFile(configuration)
        val process = EmulatorProcesses.start(commandLine, log)
        vice = process
        print("Started: ${commandLine.commandLineString}\nVICE output: ${log.path}\n")
        process.onExit().thenRun {
            if (!isProcessTerminating && !isProcessTerminated) {
                print("VICE exited.\n")
                notifyProcessTerminated(0)
            }
        }
        return process
    }

    override fun destroyProcessImpl() {
        buildHandler?.takeIf { !it.isProcessTerminated }?.destroyProcess()
        // The debugger asks VICE to quit first (DasmDebugProcess.stop); make sure it's gone, off the UI thread.
        ApplicationManager.getApplication().executeOnPooledThread {
            vice?.let { process -> if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroy() }
            notifyProcessTerminated(0)
        }
    }

    override fun detachProcessImpl() {
        notifyProcessDetached()
    }

    override fun detachIsDefault(): Boolean = false

    override fun getProcessInput(): OutputStream? = null
}
