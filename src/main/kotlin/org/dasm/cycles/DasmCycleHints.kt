package org.dasm.cycles

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.codeInsight.hint.HintManager
import com.intellij.codeInsight.hints.declarative.EndOfLinePosition
import com.intellij.codeInsight.hints.declarative.HintFormat
import com.intellij.codeInsight.hints.declarative.InlayHintsCollector
import com.intellij.codeInsight.hints.declarative.InlayHintsProvider
import com.intellij.codeInsight.hints.declarative.InlayTreeSink
import com.intellij.codeInsight.hints.declarative.OwnBypassCollector
import com.intellij.execution.RunManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import org.dasm.inspection.DasmFiles
import org.dasm.psi.DasmFile
import org.dasm.resolve.DasmIncludeGraph
import org.dasm.run.DasmListing
import org.dasm.run.DasmOutputs
import org.dasm.run.DasmRunConfiguration
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

/** The last build of the program a source file belongs to: its listing (`<main>.lst`, written by the run configuration). */
class DasmBuild(val listing: DasmListing, val listingFile: File, private val built: Long, private val sources: List<VirtualFile>) {
    /** A source of the program was changed after the build (saved or not): addresses and modes may have moved. */
    fun isStale(): Boolean {
        val documents = FileDocumentManager.getInstance()
        return sources.any { it.timeStamp > built || documents.isFileModified(it) }
    }

    val builtAt: String get() = SimpleDateFormat("HH:mm:ss").format(Date(built))

    companion object {
        private val cache = ConcurrentHashMap<String, Pair<Long, DasmListing>>()

        /** A build finished: show the new listing's cycle counts and addresses. */
        fun built(project: Project) {
            ApplicationManager.getApplication().invokeLater({
                val psiManager = PsiManager.getInstance(project)
                FileEditorManager.getInstance(project).openFiles
                    .mapNotNull { psiManager.findFile(it) as? DasmFile }
                    // Deprecated in 2025.3; its replacement restart(PsiFile, Object) is not in 2025.2.
                    .forEach { @Suppress("DEPRECATION") DaemonCodeAnalyzer.getInstance(project).restart(it) }
                org.dasm.run.DasmAddressGutter.refresh()
            }, project.disposed)
        }

        /**
         * The newest listing among the main files above [file] (and [file] itself) that has code from [file];
         * null if there is none.
         */
        fun of(project: Project, file: VirtualFile): DasmBuild? {
            val graph = DasmIncludeGraph.getInstance(project)
            val source = File(file.path)
            return (graph.ancestors(file) + file)
                .mapNotNull { main -> DasmOutputs.forMain(File(main.path)).listing.takeIf { it.isFile }?.let { main to it } }
                .sortedByDescending { it.second.lastModified() }
                .firstNotNullOfOrNull { (main, lst) ->
                    val listing = parse(project, main, lst) ?: return@firstNotNullOfOrNull null
                    if (!listing.hasCode(source)) return@firstNotNullOfOrNull null
                    DasmBuild(listing, lst, lst.lastModified(), listOf(main) + graph.descendants(main))
                }
        }

        private fun parse(project: Project, main: VirtualFile, lst: File): DasmListing? {
            val modified = lst.lastModified()
            cache[lst.path]?.let { (time, listing) -> if (time == modified) return listing }
            val listing = try {
                DasmListing.parse(lst.readText(Charsets.ISO_8859_1), workDir(project, main))
            } catch (_: Exception) {
                return null
            }
            cache[lst.path] = modified to listing
            return listing
        }

        /** Where dasm ran (the listing's paths are relative to it): the run configuration's, else the main file's folder. */
        private fun workDir(project: Project, main: VirtualFile): File {
            val mainFile = File(main.path).canonicalFile
            val configured = RunManager.getInstance(project).allConfigurationsList.filterIsInstance<DasmRunConfiguration>()
                .firstOrNull { it.mainFile.isNotBlank() && File(it.mainFile).canonicalFile == mainFile }
                ?.workingDirectory?.takeIf { it.isNotBlank() }
            return File(configured ?: mainFile.parent)
        }
    }
}

/** Cycle counts at the end of instruction lines; from the last build, 6502 programs only. */
class DasmCycleHintsProvider : InlayHintsProvider {
    override fun createCollector(file: PsiFile, editor: Editor): InlayHintsCollector? {
        if (file !is DasmFile) return null
        return object : OwnBypassCollector {
            override fun collectHintsForFile(file: PsiFile, sink: InlayTreeSink) {
                val context = DasmCycleContext.of(file) ?: return
                for (line in 0 until context.document.lineCount) {
                    val cycles = context.line(line) ?: continue
                    sink.addPresentation(EndOfLinePosition(line), emptyList(), context.tooltip(cycles), HintFormat.default) {
                        text((if (context.stale) "~" else "") + cycles.cycles.text + "c", null)
                    }
                }
            }
        }
    }
}

/** A dasm file with its build, for the hints and the action. */
internal class DasmCycleContext(val document: Document, private val build: DasmBuild, private val source: File) {
    val stale = build.isStale()

    /** Cycles of the 0-based [line]. */
    fun line(line: Int): DasmLineCycles.LineCycles? = DasmLineCycles.of(build.listing, source, line + 1, text(line))

    fun text(line: Int): String = document.getText(TextRange(document.getLineStartOffset(line), document.getLineEndOffset(line)))

    fun total(lines: IntRange) = DasmLineCycles.total(build.listing, source, lines.associate { it + 1 to text(it) })

    fun tooltip(c: DasmLineCycles.LineCycles): String {
        val op = c.opcode
        val name = (op.mnemonic.uppercase() + " " + op.modeText).trim()
        val cycles = c.cycles
        val what = when {
            cycles.branch -> "${cycles.min} cycles not taken, " +
                (if (cycles.takenMin == cycles.max) "${cycles.max}" else "${cycles.takenMin}-${cycles.max}") +
                " taken (+1 if the target is on another page)"
            cycles.min == cycles.max -> "${cycles.min} cycles"
            else -> "${cycles.min} cycles, ${cycles.max} if the indexed address crosses a page"
        }
        val times = if (c.count > 1) " (assembled ${c.count} times)" else ""
        val built = if (stale) "Sources changed since the build at ${build.builtAt}: rebuild to refresh." else "From the build at ${build.builtAt}."
        return "$name: $what$times. CPU cycles; on the Plus/4 the TED takes extra ones. $built"
    }

    companion object {
        fun of(file: PsiFile): DasmCycleContext? {
            val vf = file.originalFile.virtualFile ?: return null
            if (DasmFiles.usesProcessorOtherThan6502(file)) return null
            val document = PsiDocumentManager.getInstance(file.project).getDocument(file) ?: return null
            val build = DasmBuild.of(file.project, vf) ?: return null
            return DasmCycleContext(document, build, File(vf.path))
        }
    }
}

/** Editor → Count 6502 Cycles: the cycles of the selected lines. */
class DasmCountCyclesAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null && e.getData(CommonDataKeys.PSI_FILE) is DasmFile
        e.presentation.isEnabled = editor?.selectionModel?.hasSelection() == true
    }

    override fun actionPerformed(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val file = e.getData(CommonDataKeys.PSI_FILE) ?: return
        val context = DasmCycleContext.of(file)
        if (context == null) {
            HintManager.getInstance().showErrorHint(editor, "No cycle counts: build the program first (6502 only)")
            return
        }
        val selection = editor.selectionModel
        val document = editor.document
        val first = document.getLineNumber(selection.selectionStart)
        var last = document.getLineNumber(selection.selectionEnd)
        if (last > first && selection.selectionEnd == document.getLineStartOffset(last)) last--
        HintManager.getInstance().showInformationHint(editor, message(context.total(first..last), context.stale))
    }

    companion object {
        fun message(t: DasmLineCycles.Total, stale: Boolean): String {
            val n = t.instructions.size
            val cycles = if (t.min == t.max) "${t.min} cycles" else "${t.min}-${t.max} cycles"
            val parts = mutableListOf("$n instruction${if (n == 1) "" else "s"}: $cycles")
            if (t.branches) parts += "branches counted not taken - taken"
            if (t.notCounted > 0) parts += "${t.notCounted} line${if (t.notCounted == 1) "" else "s"} with code not counted (macro calls, data, or edited since the build)"
            if (stale) parts += "sources changed since the build"
            return parts.joinToString("; ")
        }
    }
}
