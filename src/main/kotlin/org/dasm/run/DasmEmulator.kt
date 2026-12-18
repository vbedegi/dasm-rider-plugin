package org.dasm.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.util.execution.ParametersListUtil
import java.io.File

/** What to start after a successful build. */
enum class DasmEmulator(val title: String) {
    NONE("None (build only)"),
    VICE("VICE (with labels for its monitor)"),
    YAPE("yape"),
}

/**
 * Files and command lines for starting the built program in an emulator.
 *
 * VICE: `<vice> <extra args> -moncommands <main>.mon -autostart <main>.prg`, where `<main>.vs` holds the labels
 * converted from dasm's symbol file and `<main>.mon` loads them (`ll`), then sets the breakpoints and runs the
 * user's monitor commands (e.g. `break .irqmain`). Checked with VICE 3.9 GTK xplus4: breakpoints set this way
 * survive autostart, and VICE stays stopped in its monitor window.
 */
object DasmEmulatorLaunch {
    data class ViceFiles(val labels: File, val commands: File)

    fun viceFiles(main: File): ViceFiles {
        val dir = main.absoluteFile.parentFile
        val base = main.nameWithoutExtension
        return ViceFiles(File(dir, "$base.vs"), File(dir, "$base.mon"))
    }

    /**
     * Content of the `-moncommands` file: load labels, the IDE's breakpoints ([breakCommands]),
     * then the user's commands. No final `x`: VICE runs the program anyway once the file is read, and with an
     * `x` at the end it resumes right after hitting a breakpoint (checked with VICE 3.9 GTK xplus4, 2026-12-02).
     */
    fun monitorCommands(labels: File, userCommands: String, breakCommands: List<String> = emptyList()): String = buildString {
        append("ll \"").append(labels.absolutePath).append("\"\n")
        breakCommands.forEach { append(it).append('\n') }
        userCommands.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith(";") }
            .forEach { append(it).append('\n') }
    }

    /** Writes `<main>.vs` and `<main>.mon` from the build's symbol file. */
    fun writeViceFiles(main: File, userCommands: String, breakCommands: List<String> = emptyList()): ViceFiles {
        val files = viceFiles(main)
        val symbols = DasmOutputs.forMain(main).symbols
        files.labels.writeText(DasmViceLabels.convert(symbols.readText(Charsets.ISO_8859_1)))
        files.commands.writeText(monitorCommands(files.labels, userCommands, breakCommands))
        return files
    }

    /**
     * Autostart without the drive: the PRG is injected into RAM once the machine is at READY, then RUN is typed
     * (no SEARCHING / LOADING), and no random initial delay. Placed before the user's extra arguments, which can
     * override them (VICE applies options in order). The binary monitor's autostart (Debug) follows them too.
     */
    val VICE_FAST_AUTOSTART = listOf("-autostartprgmode", "1", "+autostart-delay-random")

    /** `<vice> <fast autostart> <extra args> -moncommands <main>.mon -autostart <main>.prg`; see [monitorCommands]. */
    fun viceCommandLine(vice: String, extraArgs: String, files: ViceFiles, program: File): GeneralCommandLine =
        GeneralCommandLine(listOf(vice) + VICE_FAST_AUTOSTART + ParametersListUtil.parse(extraArgs) +
            listOf("-moncommands", files.commands.absolutePath, "-autostart", program.absolutePath))
            .withWorkDirectory(program.absoluteFile.parentFile)

    fun yapeCommandLine(yape: String, extraArgs: String, program: File): GeneralCommandLine =
        GeneralCommandLine(listOf(yape) + ParametersListUtil.parse(extraArgs) + program.absolutePath)
            .withWorkDirectory(program.absoluteFile.parentFile)

    /** Executable from the run configuration, else the plugin-wide setting; null with a reason if missing. */
    fun resolveExecutable(configured: String?, global: String?, what: String): Pair<String?, String?> {
        val path = configured?.trim().takeUnless { it.isNullOrEmpty() } ?: global?.trim().takeUnless { it.isNullOrEmpty() }
            ?: return null to "$what executable is not set (Settings → Tools → dasm, or the run configuration)"
        return if (File(path).isFile) path to null else null to "$what not found at '$path'"
    }
}
