package org.dasm.run

import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.OpenFileHyperlinkInfo
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import java.io.File

/**
 * Turns dasm errors in GNU format (`-E2`: `sub/inc.asm:12: error: ...`) into links to the source line.
 * Relative paths are resolved against the folder dasm ran in. dasm's "Unresolved Symbol List" has no
 * file or line and stays plain text.
 */
class DasmErrorFilter(private val project: Project, private val workDir: File) : Filter {
    override fun applyFilter(line: String, entireLength: Int): Filter.Result? {
        val text = line.trimEnd('\n', '\r')
        val match = PATTERN.find(text) ?: return null
        val path = match.groupValues[1]
        val lineNumber = match.groupValues[2].toIntOrNull() ?: return null
        val file = File(path).let { if (it.isAbsolute) it else File(workDir, path) }
        val vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file.normalize()) ?: return null
        val lineStart = entireLength - line.length
        val range = match.groups[1]!!.range.first..match.groups[2]!!.range.last
        return Filter.Result(
            lineStart + range.first,
            lineStart + range.last + 1,
            OpenFileHyperlinkInfo(project, vf, (lineNumber - 1).coerceAtLeast(0)),
        )
    }

    companion object {
        /** `<path>:<line>: <kind>:` — the path may contain a drive letter (`C:\x\a.asm:3: error:`). */
        private val PATTERN = Regex("""^(.+?):(\d+): (?:error|warning|fatal)\b""", RegexOption.IGNORE_CASE)
    }
}
