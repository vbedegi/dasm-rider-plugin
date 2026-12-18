package org.dasm.run

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.breakpoints.XBreakpointProperties
import com.intellij.xdebugger.breakpoints.XLineBreakpointType
import org.dasm.DasmFileType
import org.dasm.psi.DasmInstruction
import org.dasm.psi.DasmMacroCall
import java.io.File

/**
 * Gutter breakpoints in dasm files. There is no debugger session: when the program is started in VICE,
 * each enabled breakpoint becomes a `break` command in VICE's monitor.
 * Allowed on lines with an instruction or a macro call, also inside a macro body (one stop per expansion).
 */
class DasmLineBreakpointType : XLineBreakpointType<XBreakpointProperties<*>>(ID, "dasm Breakpoints (sent to VICE)") {
    override fun createBreakpointProperties(file: VirtualFile, line: Int): XBreakpointProperties<*>? = null

    override fun canPutAt(file: VirtualFile, line: Int, project: Project): Boolean {
        if (file.fileType != DasmFileType) return false
        val document = FileDocumentManager.getInstance().getDocument(file) ?: return false
        if (line < 0 || line >= document.lineCount) return false
        val psi = PsiDocumentManager.getInstance(project).getPsiFile(document) ?: return false
        val start = document.getLineStartOffset(line)
        val end = document.getLineEndOffset(line)
        var offset = start
        while (offset < end) {
            val leaf = psi.findElementAt(offset) ?: break
            val statement = PsiTreeUtil.getParentOfType(leaf, DasmInstruction::class.java, DasmMacroCall::class.java)
            if (statement != null && statement.textRange.startOffset in start until end) return true
            offset = leaf.textRange.endOffset
        }
        return false
    }

    companion object {
        const val ID = "dasm-vice-line"
    }
}

object DasmBreakpoints {
    /** An enabled breakpoint: file and 1-based line. */
    data class Location(val file: File, val line: Int)

    /** Enabled dasm breakpoints of [project]. */
    fun enabled(project: Project): List<Location> = ApplicationManager.getApplication().runReadAction(Computable {
        val type = XLineBreakpointType.EXTENSION_POINT_NAME.findExtension(DasmLineBreakpointType::class.java)
            ?: return@Computable emptyList()
        XDebuggerManager.getInstance(project).breakpointManager.getBreakpoints(type)
            .filter { it.isEnabled }
            .mapNotNull { bp ->
                val vf = VirtualFileManager.getInstance().findFileByUrl(bp.fileUrl) ?: return@mapNotNull null
                if (!vf.isInLocalFileSystem) return@mapNotNull null
                Location(File(vf.path), bp.line + 1)
            }
    })

    /**
     * VICE `break` commands for [breakpoints] (one per address; a macro body line has one per expansion),
     * and the breakpoints that have no address in [listing] (line not assembled, or file not part of the build).
     */
    fun breakCommands(listing: DasmListing, breakpoints: List<Location>): Pair<List<String>, List<Location>> {
        val commands = mutableListOf<String>()
        val unmapped = mutableListOf<Location>()
        for (bp in breakpoints.sortedWith(compareBy({ it.file.path }, { it.line }))) {
            val addresses = listing.addressesOf(bp.file, bp.line)
            if (addresses.isEmpty()) unmapped += bp
            addresses.forEach { commands += "break $%04x".format(it) }
        }
        return commands.distinct() to unmapped
    }
}
