package org.dasm.run

import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jdom.Element
import java.io.File
import java.nio.file.Files

class DasmEmulatorLaunchTest : BasePlatformTestCase() {
    private lateinit var dir: File
    private lateinit var main: File
    private lateinit var fakeVice: File

    override fun setUp() {
        super.setUp()
        dir = Files.createTempDirectory("dasm-emu").toFile()
        main = File(dir, "v1.asm").apply { writeText("\tnop\n") }
        File(dir, "v1.sym").writeText("--- Symbol List\r\nirqmain                  2dfd              (R )\r\n--- End of Symbol List.\r\n")
        fakeVice = File(dir, "xplus4.exe").apply { writeText("") }
    }

    override fun tearDown() {
        try {
            dir.deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    private fun configuration(emulator: DasmEmulator) =
        (ConfigurationTypeUtil.findConfigurationType(DasmRunConfigurationType::class.java).configurationFactories[0]
            .createTemplateConfiguration(project) as DasmRunConfiguration).apply {
            mainFile = main.path
            this.emulator = emulator
            emulatorPath = fakeVice.path
            emulatorArgs = "-silent"
            monitorCommands = "break .irqmain\n; a comment\n\nwatch store \$ff19"
        }

    fun testViceCommandLineAndFiles() {
        val commandLine = DasmRunState.emulatorToStart(configuration(DasmEmulator.VICE), exitCode = 0)!!
        val files = DasmEmulatorLaunch.viceFiles(main)
        assertEquals(
            listOf(fakeVice.path, "-autostartprgmode", "1", "+autostart-delay-random", "-silent", "-moncommands", files.commands.absolutePath, "-autostart", File(dir, "v1.prg").absolutePath),
            commandLine.getCommandLineList(null),
        )
        assertEquals("al C:2dfd .irqmain\n", files.labels.readText())
        assertEquals(
            "ll \"${files.labels.absolutePath}\"\nbreak .irqmain\nwatch store \$ff19\n",
            files.commands.readText(),
        )
    }

    fun testFailedBuildStartsNothing() {
        assertNull(DasmRunState.emulatorToStart(configuration(DasmEmulator.VICE), exitCode = 3))
        assertFalse("no label file after a failed build", DasmEmulatorLaunch.viceFiles(main).labels.exists())
    }

    fun testNoEmulatorSelected() {
        assertNull(DasmRunState.emulatorToStart(configuration(DasmEmulator.NONE), exitCode = 0))
    }

    fun testYapeCommandLine() {
        val commandLine = DasmRunState.emulatorToStart(configuration(DasmEmulator.YAPE), exitCode = 0)!!
        assertEquals(listOf(fakeVice.path, "-silent", File(dir, "v1.prg").absolutePath), commandLine.getCommandLineList(null))
        assertFalse(DasmEmulatorLaunch.viceFiles(main).labels.exists())
    }

    fun testMissingEmulatorIsAClearError() {
        val configuration = configuration(DasmEmulator.VICE).apply { emulatorPath = File(dir, "nope.exe").path }
        assertEquals("VICE not found at '${File(dir, "nope.exe").path}'", configuration.emulatorExecutable().second)
    }

    fun testEmulatorSettingsSurviveSaveAndLoad() {
        val element = Element("configuration")
        configuration(DasmEmulator.VICE).writeExternal(element)
        val loaded = ConfigurationTypeUtil.findConfigurationType(DasmRunConfigurationType::class.java).configurationFactories[0]
            .createTemplateConfiguration(project) as DasmRunConfiguration
        loaded.readExternal(element)
        assertEquals(DasmEmulator.VICE, loaded.emulator)
        assertEquals(fakeVice.path, loaded.emulatorPath)
        assertEquals("-silent", loaded.emulatorArgs)
        assertTrue(loaded.monitorCommands.contains("break .irqmain"))
    }
}
