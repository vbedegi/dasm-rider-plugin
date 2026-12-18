package org.dasm.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.ExecutionResult
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.LocatableConfigurationBase
import com.intellij.execution.configurations.LocatableRunConfigurationOptions
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.process.KillableColoredProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.openapi.vfs.LocalFileSystem
import org.dasm.DasmIcons
import java.io.File

class DasmRunConfigurationType : ConfigurationTypeBase(
    ID, "dasm", "Assemble a source file with dasm", NotNullLazyValue.createValue { DasmIcons.FILE },
) {
    init {
        addFactory(DasmConfigurationFactory(this))
    }

    companion object {
        const val ID = "DasmRunConfiguration"
    }
}

class DasmConfigurationFactory(type: DasmRunConfigurationType) : ConfigurationFactory(type) {
    override fun getId(): String = DasmRunConfigurationType.ID

    override fun createTemplateConfiguration(project: Project): RunConfiguration =
        DasmRunConfiguration(project, this, "dasm")

    override fun getOptionsClass(): Class<out BaseState> = DasmRunConfigurationOptions::class.java
}

class DasmRunConfigurationOptions : LocatableRunConfigurationOptions() {
    /** Main source file (absolute path). */
    var mainFile by string("")

    /** dasm executable for this configuration; empty: the plugin-wide setting, then `dasm` on PATH. */
    var dasmPath by string("")

    /** Extra dasm options, e.g. `-v3 -p4 -Ddemo=0`. */
    var options by string("")

    /** Folder dasm runs in; empty: the main file's folder. */
    var workingDirectory by string("")

    /** [DasmEmulator] name: what to start after a successful build. */
    var emulator by string(DasmEmulator.NONE.name)

    /** Emulator executable for this configuration; empty: the plugin-wide setting. */
    var emulatorPath by string("")

    /** Extra emulator arguments. */
    var emulatorArgs by string("")

    /** VICE monitor commands run before the program starts, one per line (e.g. `break .irqmain`). */
    var monitorCommands by string("")
}

/** Assembles [mainFile] with dasm; outputs (.prg, .lst, .sym) go next to it. */
class DasmRunConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    LocatableConfigurationBase<DasmRunConfigurationOptions>(project, factory, name) {

    public override fun getOptions(): DasmRunConfigurationOptions = super.getOptions() as DasmRunConfigurationOptions

    var mainFile: String
        get() = options.mainFile.orEmpty()
        set(value) { options.mainFile = value }

    var dasmPath: String
        get() = options.dasmPath.orEmpty()
        set(value) { options.dasmPath = value }

    var dasmOptions: String
        get() = options.options.orEmpty()
        set(value) { options.options = value }

    var workingDirectory: String
        get() = options.workingDirectory.orEmpty()
        set(value) { options.workingDirectory = value }

    var emulator: DasmEmulator
        get() = DasmEmulator.entries.firstOrNull { it.name == options.emulator } ?: DasmEmulator.NONE
        set(value) { options.emulator = value.name }

    var emulatorPath: String
        get() = options.emulatorPath.orEmpty()
        set(value) { options.emulatorPath = value }

    var emulatorArgs: String
        get() = options.emulatorArgs.orEmpty()
        set(value) { options.emulatorArgs = value }

    var monitorCommands: String
        get() = options.monitorCommands.orEmpty()
        set(value) { options.monitorCommands = value }

    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = DasmRunConfigurationEditor(project)

    override fun checkConfiguration() {
        if (mainFile.isBlank()) throw RuntimeConfigurationError("No main source file")
        if (!File(mainFile).isFile) throw RuntimeConfigurationError("Main source file not found: $mainFile")
        if (workingDirectory.isNotBlank() && !File(workingDirectory).isDirectory) {
            throw RuntimeConfigurationError("Working directory not found: $workingDirectory")
        }
        val (_, problem) = DasmCommandLine.resolveExecutable(dasmPath, DasmSettings.getInstance().state.dasmPath)
        if (problem != null) throw RuntimeConfigurationError(problem)
        emulatorExecutable().second?.let { throw RuntimeConfigurationError(it) }
    }

    /** The emulator to start (null if none is selected) and, if it can't be found, why. */
    fun emulatorExecutable(): Pair<String?, String?> {
        val settings = DasmSettings.getInstance().state
        return when (emulator) {
            DasmEmulator.NONE -> null to null
            DasmEmulator.VICE -> DasmEmulatorLaunch.resolveExecutable(emulatorPath, settings.vicePath, "VICE")
            DasmEmulator.YAPE -> DasmEmulatorLaunch.resolveExecutable(emulatorPath, settings.yapePath, "yape")
        }
    }

    /**
     * Emulator command line for the built program. For VICE this writes the label and command files first,
     * including the IDE's enabled dasm breakpoints (mapped to addresses through the listing); messages about
     * breakpoints go to [notes].
     */
    fun emulatorCommandLine(notes: MutableList<String> = mutableListOf()): GeneralCommandLine? {
        if (emulator == DasmEmulator.NONE) return null
        val (exe, problem) = emulatorExecutable()
        if (exe == null) throw ExecutionException(problem)
        val main = File(mainFile)
        val program = DasmOutputs.forMain(main).program
        return when (emulator) {
            DasmEmulator.VICE -> {
                val breakCommands = breakpointCommands(main, notes)
                DasmEmulatorLaunch.viceCommandLine(exe, emulatorArgs, DasmEmulatorLaunch.writeViceFiles(main, monitorCommands, breakCommands), program)
            }
            DasmEmulator.YAPE -> DasmEmulatorLaunch.yapeCommandLine(exe, emulatorArgs, program)
            DasmEmulator.NONE -> null
        }
    }

    /** `break $addr` commands for the IDE's enabled dasm breakpoints. */
    private fun breakpointCommands(main: File, notes: MutableList<String>): List<String> {
        val breakpoints = DasmBreakpoints.enabled(project)
        if (breakpoints.isEmpty()) return emptyList()
        val listingFile = DasmOutputs.forMain(main).listing
        if (!listingFile.isFile) {
            notes += "No listing (${listingFile.name}); breakpoints not sent to VICE."
            return emptyList()
        }
        val workDir = workingDirectory.takeIf { it.isNotBlank() }?.let(::File) ?: main.absoluteFile.parentFile
        val listing = DasmListing.parse(listingFile.readText(Charsets.ISO_8859_1), workDir)
        val (commands, unmapped) = DasmBreakpoints.breakCommands(listing, breakpoints)
        for (bp in unmapped) notes += "Breakpoint at ${bp.file.name}:${bp.line} has no code in this build; not sent to VICE."
        if (commands.isNotEmpty()) notes += "${breakpoints.size - unmapped.size} breakpoint(s) sent to VICE (${commands.size} address(es))."
        return commands
    }

    /** The command line for the current settings; throws with a readable message if dasm or the file is missing. */
    fun commandLine(): GeneralCommandLine {
        if (mainFile.isBlank() || !File(mainFile).isFile) throw ExecutionException("Main source file not found: $mainFile")
        val (dasm, problem) = DasmCommandLine.resolveExecutable(dasmPath, DasmSettings.getInstance().state.dasmPath)
        if (dasm == null) throw ExecutionException(problem)
        val workDir = workingDirectory.takeIf { it.isNotBlank() }?.let(::File)
        return DasmCommandLine.build(dasm, File(mainFile), workDir, dasmOptions)
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState =
        DasmRunState(environment, this)

    override fun suggestedName(): String = "dasm " + File(mainFile).name
}

class DasmRunState(environment: ExecutionEnvironment, private val configuration: DasmRunConfiguration) :
    CommandLineState(environment) {

    /** After a successful build, start the selected emulator; a failed build starts nothing. */
    override fun execute(executor: Executor, runner: ProgramRunner<*>): ExecutionResult {
        val result = super.execute(executor, runner)
        val console = result.executionConsole as? ConsoleView
        if (configuration.emulator != DasmEmulator.NONE) {
            result.processHandler.addProcessListener(object : ProcessListener {
                override fun processTerminated(event: ProcessEvent) {
                    try {
                        val notes = mutableListOf<String>()
                        val commandLine = emulatorToStart(configuration, event.exitCode, notes)
                        if (commandLine == null) {
                            console?.print("\nBuild failed; ${configuration.emulator.title} not started.\n", ConsoleViewContentType.ERROR_OUTPUT)
                            return
                        }
                        val log = EmulatorProcesses.restart(configuration, commandLine)
                        console?.print("\nStarted: ${commandLine.commandLineString}\n", ConsoleViewContentType.SYSTEM_OUTPUT)
                        console?.print("Emulator output: ${log.path}\n", ConsoleViewContentType.SYSTEM_OUTPUT)
                        for (note in notes) console?.print("$note\n", ConsoleViewContentType.SYSTEM_OUTPUT)
                    } catch (e: Exception) {
                        console?.print("\nCould not start ${configuration.emulator.title}: ${e.message}\n", ConsoleViewContentType.ERROR_OUTPUT)
                    }
                }
            })
        }
        return result
    }

    companion object {
        /**
         * The emulator command line to start after a build that ended with [exitCode], or null if the build
         * failed. For VICE this also writes the label and monitor command files.
         */
        fun emulatorToStart(
            configuration: DasmRunConfiguration,
            exitCode: Int,
            notes: MutableList<String> = mutableListOf(),
        ): GeneralCommandLine? = if (exitCode != 0) null else configuration.emulatorCommandLine(notes)
    }

    override fun startProcess(): ProcessHandler {
        val commandLine = configuration.commandLine()
        consoleBuilder = TextConsoleBuilderFactory.getInstance().createBuilder(environment.project).also {
            it.addFilter(DasmErrorFilter(environment.project, commandLine.workDirectory))
        }
        val handler = KillableColoredProcessHandler(commandLine)
        ProcessTerminatedListener.attach(handler)
        // Let the IDE see the new .prg / .lst / .sym files.
        handler.addProcessListener(object : ProcessListener {
            override fun processTerminated(event: ProcessEvent) {
                val outputs = DasmOutputs.forMain(File(configuration.mainFile))
                LocalFileSystem.getInstance().refreshIoFiles(listOf(outputs.program, outputs.listing, outputs.symbols), true, false) { org.dasm.cycles.DasmBuild.built(configuration.project) }
            }
        })
        return handler
    }
}

/** The emulator started by each run configuration; a new run closes the previous one first. */
object EmulatorProcesses {
    private val running = java.util.concurrent.ConcurrentHashMap<String, Process>()

    /**
     * Starts [commandLine] with its output going to a log file (returned), not to a pipe: VICE writes ~12 KB of
     * log at startup, and an unread pipe (a few KB on Windows) fills up and freezes it. stdin is closed.
     */
    fun start(commandLine: GeneralCommandLine, log: File): Process {
        val process = commandLine.toProcessBuilder()
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.to(log))
            .start()
        process.outputStream.close()
        return process
    }

    fun logFile(configuration: DasmRunConfiguration): File =
        File(com.intellij.openapi.application.PathManager.getLogPath(), "dasm-emulator.log")

    fun restart(configuration: DasmRunConfiguration, commandLine: GeneralCommandLine): File {
        val key = configuration.project.locationHash + "/" + configuration.name
        running.remove(key)?.let { if (it.isAlive) it.destroy() }
        val log = logFile(configuration)
        running[key] = start(commandLine, log)
        return log
    }
}
