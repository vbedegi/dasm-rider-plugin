package org.dasm.run

import com.intellij.codeInsight.hint.HintManager
import com.intellij.execution.RunManager
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.TextAnnotationGutterProvider
import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.editor.ex.EditorGutterComponentEx
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import org.dasm.DasmFileType
import org.dasm.cycles.DasmBuild
import java.awt.Color
import java.io.File

/** Addresses of a source line in a listing, as shown in the gutter: the first one, `+` if there are more. */
object DasmAddressText {
    fun of(listing: DasmListing, file: File, line: Int): String? {
        val addresses = listing.addressesOf(file, line)
        if (addresses.isEmpty()) return null
        return "%04x".format(addresses.first()) + if (addresses.size > 1) "+" else ""
    }
}

/**
 * The optional address column in the gutter of dasm editors (right-click the gutter → Show 6502 Addresses): each code
 * line's address from the last build, grey once the sources changed after it. On or off for all editors, remembered.
 */
object DasmAddressGutter {
    private const val SETTING = "dasm.gutter.addresses"
    private val PROVIDER = Key.create<Provider>("dasm.address.gutter")

    var enabled: Boolean
        get() = PropertiesComponent.getInstance().getBoolean(SETTING, false)
        set(value) = PropertiesComponent.getInstance().setValue(SETTING, value, false)

    /** Shows or hides the column in [editor] according to [enabled]. */
    fun apply(editor: Editor) {
        val project = editor.project ?: return
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
        if (file.fileType != DasmFileType) return
        val current = editor.getUserData(PROVIDER)
        if (enabled && current == null) {
            val provider = Provider(project, file, editor)
            editor.putUserData(PROVIDER, provider)
            editor.gutter.registerTextAnnotation(provider)
        } else if (!enabled && current != null) {
            editor.putUserData(PROVIDER, null)
            editor.gutter.closeTextAnnotations(listOf(current))
        }
    }

    fun applyToAll() = EditorFactory.getInstance().allEditors.forEach(::apply)

    /** A build finished: re-read the listing in every editor that shows the column. */
    fun refresh() {
        for (editor in EditorFactory.getInstance().allEditors) {
            val provider = editor.getUserData(PROVIDER) ?: continue
            provider.invalidate()
            (editor.gutter as? EditorGutterComponentEx)?.revalidateMarkup()
        }
    }

    private class Provider(private val project: Project, private val file: VirtualFile, private val editor: Editor) : TextAnnotationGutterProvider {
        private var build: DasmBuild? = null
        private var readAt = 0L

        fun invalidate() {
            readAt = 0
        }

        /** The build, looked up at most once a second (this is called for every painted line). */
        private fun build(): DasmBuild? {
            val now = System.currentTimeMillis()
            if (now - readAt > 1000) {
                build = DasmBuild.of(project, file)
                readAt = now
            }
            return build
        }

        override fun getLineText(line: Int, editor: Editor): String? =
            build()?.let { DasmAddressText.of(it.listing, File(file.path), line + 1) }

        override fun getToolTip(line: Int, editor: Editor): String? {
            val build = build() ?: return null
            val addresses = build.listing.addressesOf(File(file.path), line + 1)
            if (addresses.isEmpty()) return null
            val shown = addresses.take(8).joinToString(", ") { "$%04x".format(it) } + if (addresses.size > 8) ", …" else ""
            val stale = if (build.isStale()) "; the sources changed since" else ""
            return "$shown (build of ${build.builtAt}$stale)"
        }

        override fun getStyle(line: Int, editor: Editor): EditorFontType = EditorFontType.PLAIN

        override fun getColor(line: Int, editor: Editor): ColorKey =
            if (build()?.isStale() == true) EditorColors.LINE_NUMBERS_COLOR else EditorColors.ANNOTATIONS_COLOR

        override fun getBgColor(line: Int, editor: Editor): Color? = null

        override fun getPopupActions(line: Int, editor: Editor): List<AnAction> = emptyList()

        override fun gutterClosed() {
            editor.putUserData(PROVIDER, null)
        }
    }
}

/** Gutter popup: Show 6502 Addresses (on / off for all dasm editors). */
class DasmShowAddressesAction : ToggleAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.isEnabledAndVisible = e.getData(CommonDataKeys.VIRTUAL_FILE)?.fileType == DasmFileType
    }

    override fun isSelected(e: AnActionEvent): Boolean = DasmAddressGutter.enabled

    override fun setSelected(e: AnActionEvent, state: Boolean) {
        DasmAddressGutter.enabled = state
        DasmAddressGutter.applyToAll()
    }
}

/** Shows the address column in dasm editors opened while it is on. */
class DasmAddressGutterListener : EditorFactoryListener {
    override fun editorCreated(event: EditorFactoryEvent) = DasmAddressGutter.apply(event.editor)
}

/** Go to 6502 Address: the source line that produced an address in the last build. */
object DasmGoToAddress {
    /** `1067`, `$1067`, `0x1067` (hex; plain digits are hex, as in VICE's monitor), `#4199` (decimal), `%…`. */
    fun parse(text: String): Int? {
        val t = text.trim()
        val value = when {
            t.startsWith("$") -> t.substring(1).toIntOrNull(16)
            t.startsWith("0x", ignoreCase = true) -> t.substring(2).toIntOrNull(16)
            t.startsWith("#") -> t.substring(1).toIntOrNull()
            t.startsWith("%") -> t.substring(1).toIntOrNull(2)
            else -> t.toIntOrNull(16)
        }
        return value?.takeIf { it in 0..0xffff }
    }

    /** Where [address] came from: the instruction or data starting there, or the one it is in the middle of. */
    fun origin(listing: DasmListing, address: Int): DasmListing.Origin? {
        for (back in 0..3) {
            val origin = listing.originAt(address - back) ?: continue
            if (back == 0) return origin
            val covers = listing.codeOf(origin.line.file, origin.line.line).any { it.address == address - back && it.bytes.size > back }
            return if (covers) origin else null
        }
        return null
    }

    /** Last builds to look in: the current file's program first, then the run configurations' main files. */
    fun builds(project: Project, current: VirtualFile?): List<DasmBuild> {
        val mains = RunManager.getInstance(project).allConfigurationsList.filterIsInstance<DasmRunConfiguration>()
            .mapNotNull { c -> c.mainFile.takeIf { it.isNotBlank() }?.let { LocalFileSystem.getInstance().findFileByPath(it) } }
        return (listOfNotNull(current) + mains).mapNotNull { DasmBuild.of(project, it) }.distinctBy { it.listingFile }
    }
}

class DasmGoToAddressAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val input = Messages.showInputDialog(
            project, "Address in the last build (hex: 1067, \$1067 or 0x1067; decimal: #4199):", "Go to 6502 Address", null,
        ) ?: return
        val address = DasmGoToAddress.parse(input)
            ?: return Messages.showErrorDialog(project, "Not an address: $input", "Go to 6502 Address")
        val builds = DasmGoToAddress.builds(project, e.getData(CommonDataKeys.VIRTUAL_FILE))
        if (builds.isEmpty()) {
            return Messages.showInfoMessage(project, "No build found: build the program with a dasm run configuration first.", "Go to 6502 Address")
        }
        for (build in builds) {
            val origin = DasmGoToAddress.origin(build.listing, address) ?: continue
            val file = LocalFileSystem.getInstance().findFileByIoFile(origin.line.file) ?: continue
            OpenFileDescriptor(project, file, origin.line.line - 1, 0).navigate(true)
            val notes = listOfNotNull(
                origin.calls.firstOrNull()?.let { "Expanded from the macro call at ${it.file.name}:${it.line}" },
                if (build.isStale()) "The sources changed after the build of ${build.builtAt}" else null,
            )
            val editor = FileEditorManager.getInstance(project).selectedTextEditor
            if (notes.isNotEmpty() && editor != null) HintManager.getInstance().showInformationHint(editor, notes.joinToString(". ") + ".")
            return
        }
        Messages.showInfoMessage(project, "No line produced $%04x in the last build (${builds.first().builtAt}).".format(address), "Go to 6502 Address")
    }
}
