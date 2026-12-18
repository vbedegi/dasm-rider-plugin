package org.dasm.run

import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.RawCommandLineEditor
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.FormBuilder
import javax.swing.JComponent

class DasmRunConfigurationEditor(private val project: Project) : SettingsEditor<DasmRunConfiguration>() {
    private val mainFile = pathField("Select the Main Source File", directory = false)
    private val dasmPath = DasmSettingsConfigurable.executableField("Select the dasm Executable")
    private val options = RawCommandLineEditor()
    private val workingDirectory = pathField("Select the Working Directory", directory = true)

    private val emulator = ComboBox(DasmEmulator.entries.toTypedArray()).apply {
        renderer = SimpleListCellRenderer.create("") { it.title }
        addActionListener { updateEmulatorFields() }
    }
    private val emulatorPath = DasmSettingsConfigurable.executableField("Select the Emulator Executable")
    private val emulatorArgs = RawCommandLineEditor()
    private val monitorCommands = JBTextArea(4, 40)

    override fun resetEditorFrom(configuration: DasmRunConfiguration) {
        mainFile.text = configuration.mainFile
        dasmPath.text = configuration.dasmPath
        options.text = configuration.dasmOptions
        workingDirectory.text = configuration.workingDirectory
        emulator.selectedItem = configuration.emulator
        emulatorPath.text = configuration.emulatorPath
        emulatorArgs.text = configuration.emulatorArgs
        monitorCommands.text = configuration.monitorCommands
        updateEmulatorFields()
    }

    override fun applyEditorTo(configuration: DasmRunConfiguration) {
        configuration.mainFile = mainFile.text.trim()
        configuration.dasmPath = dasmPath.text.trim()
        configuration.dasmOptions = options.text.trim()
        configuration.workingDirectory = workingDirectory.text.trim()
        configuration.emulator = emulator.selectedItem as? DasmEmulator ?: DasmEmulator.NONE
        configuration.emulatorPath = emulatorPath.text.trim()
        configuration.emulatorArgs = emulatorArgs.text.trim()
        configuration.monitorCommands = monitorCommands.text.trim()
    }

    override fun createEditor(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent("Main source file:", mainFile)
        .addLabeledComponent("dasm options:", options)
        .addTooltip("e.g. -v3 -p4 -Ddemo=0. -o, -l, -s and -E2 are added automatically; outputs go next to the source.")
        .addLabeledComponent("Working directory (empty: source folder):", workingDirectory)
        .addLabeledComponent("dasm executable (empty: Settings → Tools → dasm):", dasmPath)
        .addComponent(TitledSeparator("After a successful build"))
        .addLabeledComponent("Start:", emulator)
        .addLabeledComponent("Emulator executable (empty: Settings → Tools → dasm):", emulatorPath)
        .addLabeledComponent("Emulator arguments:", emulatorArgs)
        .addLabeledComponent("VICE monitor commands:", JBScrollPane(monitorCommands))
        .addTooltip("Run before the program starts, one per line, with the program's labels, e.g. break .irqmain")
        .panel

    private fun updateEmulatorFields() {
        val selected = emulator.selectedItem as? DasmEmulator ?: DasmEmulator.NONE
        emulatorPath.isEnabled = selected != DasmEmulator.NONE
        emulatorArgs.isEnabled = selected != DasmEmulator.NONE
        monitorCommands.isEnabled = selected == DasmEmulator.VICE
    }

    private fun pathField(title: String, directory: Boolean): TextFieldWithBrowseButton {
        val field = TextFieldWithBrowseButton()
        field.addActionListener {
            val descriptor = (if (directory) FileChooserDescriptorFactory.createSingleFolderDescriptor()
            else FileChooserDescriptor(true, false, false, false, false, false)).withTitle(title)
            val current = LocalFileSystem.getInstance().findFileByPath(field.text.trim())
            FileChooser.chooseFile(descriptor, project, field, current) { field.text = it.presentableUrl }
        }
        return field
    }
}
