package org.dasm.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.util.execution.ParametersListUtil
import java.io.File

/** Files written by one dasm build: all next to the main source file (decided 2026-11-30). */
data class DasmOutputs(val program: File, val listing: File, val symbols: File) {
    companion object {
        fun forMain(main: File): DasmOutputs {
            val dir = main.absoluteFile.parentFile
            val base = main.nameWithoutExtension
            return DasmOutputs(File(dir, "$base.prg"), File(dir, "$base.lst"), File(dir, "$base.sym"))
        }
    }
}

/**
 * Builds the dasm command line:
 * `dasm <main> -o<prg> -l<lst> -s<sym> -E2 <user options>`, run in [workDir] (default: the main file's folder,
 * which is what dasm resolves INCLUDE paths against). Paths inside [workDir] are passed relative to it,
 * like a hand-written command. `-E2` (GNU error format) makes errors clickable; the user's options come last.
 */
object DasmCommandLine {
    fun build(dasm: String, main: File, workDir: File?, userOptions: String): GeneralCommandLine {
        val dir = (workDir ?: main.absoluteFile.parentFile).absoluteFile
        val outputs = DasmOutputs.forMain(main)
        val args = mutableListOf(
            relative(main, dir),
            "-o" + relative(outputs.program, dir),
            "-l" + relative(outputs.listing, dir),
            "-s" + relative(outputs.symbols, dir),
        )
        val extra = ParametersListUtil.parse(userOptions)
        if (extra.none { it.startsWith("-E") }) args += "-E2"
        args += extra
        return GeneralCommandLine(listOf(dasm) + args)
            .withWorkDirectory(dir)
            .withCharset(Charsets.ISO_8859_1)
    }

    /**
     * The dasm executable to run: [configured] (from the run configuration), else the plugin-wide setting,
     * else `dasm` on PATH. Returns null with a reason if it cannot be found.
     */
    fun resolveExecutable(configured: String?, global: String?): Pair<String?, String?> {
        val candidate = configured?.trim().takeUnless { it.isNullOrEmpty() }
            ?: global?.trim().takeUnless { it.isNullOrEmpty() }
            ?: "dasm"
        val file = File(candidate)
        if (file.isAbsolute || candidate.contains('/') || candidate.contains('\\')) {
            return if (file.isFile) file.path to null else null to "dasm not found at '$candidate'"
        }
        val onPath = PathEnvironmentVariableUtil.findExecutableInPathOnAnyOS(candidate)
        return if (onPath != null) onPath.path to null
        else null to "dasm not found on PATH; set its location in Settings → Tools → dasm or in the run configuration"
    }

    private fun relative(file: File, dir: File): String {
        val abs = file.absoluteFile
        val rel = abs.relativeToOrNull(dir)?.path
        return if (rel != null && !rel.startsWith("..")) rel else abs.path
    }
}
