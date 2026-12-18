package org.dasm.run

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.util.ui.FormBuilder
import javax.swing.JComponent

/** Plugin-wide tool paths (Settings → Tools → dasm). Run configurations fall back to these. */
@Service(Service.Level.APP)
@State(name = "DasmSettings", storages = [Storage("dasm.xml")])
class DasmSettings : SimplePersistentStateComponent<DasmSettings.Paths>(Paths()) {
    class Paths : BaseState() {
        /** dasm executable; empty means `dasm` on PATH. */
        var dasmPath by string("")

        /** VICE emulator executable (e.g. xplus4.exe). */
        var vicePath by string("")

        /** yape executable. */
        var yapePath by string("")
    }

    companion object {
        fun getInstance(): DasmSettings = service()
    }
}

class DasmSettingsConfigurable : Configurable {
    private var dasmField: TextFieldWithBrowseButton? = null
    private var viceField: TextFieldWithBrowseButton? = null
    private var yapeField: TextFieldWithBrowseButton? = null

    override fun getDisplayName(): String = "dasm"

    override fun createComponent(): JComponent {
        val dasm = executableField("Select the dasm Executable")
        val vice = executableField("Select the VICE Emulator (e.g. xplus4.exe)")
        val yape = executableField("Select the yape Executable")
        dasmField = dasm
        viceField = vice
        yapeField = yape
        return FormBuilder.createFormBuilder()
            .addLabeledComponent("dasm executable (empty: dasm on PATH):", dasm)
            .addLabeledComponent("VICE emulator (e.g. xplus4.exe):", vice)
            .addLabeledComponent("yape:", yape)
            .addComponentFillVertically(javax.swing.JPanel(), 0)
            .panel
    }

    override fun isModified(): Boolean {
        val state = DasmSettings.getInstance().state
        return dasmField?.text.orEmpty() != state.dasmPath.orEmpty() || viceField?.text.orEmpty() != state.vicePath.orEmpty() ||
            yapeField?.text.orEmpty() != state.yapePath.orEmpty()
    }

    override fun apply() {
        val state = DasmSettings.getInstance().state
        state.dasmPath = dasmField?.text.orEmpty().trim()
        state.vicePath = viceField?.text.orEmpty().trim()
        state.yapePath = yapeField?.text.orEmpty().trim()
    }

    override fun reset() {
        val state = DasmSettings.getInstance().state
        dasmField?.text = state.dasmPath.orEmpty()
        viceField?.text = state.vicePath.orEmpty()
        yapeField?.text = state.yapePath.orEmpty()
    }

    override fun disposeUIResources() {
        dasmField = null
        viceField = null
        yapeField = null
    }

    companion object {
        /** A text field with a "…" button that picks one file. */
        fun executableField(title: String): TextFieldWithBrowseButton {
            val field = TextFieldWithBrowseButton()
            field.addActionListener {
                val descriptor = FileChooserDescriptor(true, false, false, false, false, false).withTitle(title)
                val current = LocalFileSystem.getInstance().findFileByPath(field.text.trim())
                FileChooser.chooseFile(descriptor, null, field, current) { field.text = it.presentableUrl }
            }
            return field
        }
    }
}
