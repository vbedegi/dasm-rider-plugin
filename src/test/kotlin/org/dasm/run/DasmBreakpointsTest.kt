package org.dasm.run

import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.breakpoints.XLineBreakpointType
import java.io.File
import java.nio.file.Files

class DasmBreakpointsTest : BasePlatformTestCase() {
    private val type get() = XLineBreakpointType.EXTENSION_POINT_NAME.findExtension(DasmLineBreakpointType::class.java)!!
    private val manager get() = XDebuggerManager.getInstance(project).breakpointManager
    private var dir: File? = null

    override fun tearDown() {
        try {
            WriteAction.runAndWait<Throwable> { manager.allBreakpoints.forEach { manager.removeBreakpoint(it) } }
            dir?.deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    fun testWhereBreakpointsCanBePut() {
        val text = listOf(
            "start   lda #0", //       0 instruction
            "; comment", //            1
            "", //                     2 blank
            "label", //                3 label alone
            "CONST = 5", //            4 constant
            "        add1 ptr", //     5 macro call
            "        mac add1", //     6
            "        clc", //          7 instruction inside a macro body
            "        endm", //         8
            "        dc.b 1", //       9 data
        ).joinToString("\n")
        val file = myFixture.configureByText("main.asm", text).virtualFile
        val allowed = (0..9).filter { type.canPutAt(file, it, project) }
        assertEquals(listOf(0, 5, 7), allowed)
    }

    /** Breakpoints become `break $addr` lines in the VICE command file; a line without code is reported. */
    fun testBreakpointsAreSentToVice() {
        val dasm = listOfNotNull(System.getenv("DASM_EXE"), "C:\\util\\dasm.exe").map(::File).firstOrNull { it.isFile }
            ?: return println("dasm not found; skipping")
        val dir = Files.createTempDirectory("dasm-bp").toFile().also { dir = it }
        val main = File(dir, "main.asm").apply {
            writeText(
                listOf(
                    "\tprocessor 6502", //   1
                    "\torg \$1000", //        2
                    "\tmac add1", //         3
                    "\tclc", //              4  -> $1002, $1005 (one per expansion)
                    "\tadc #1", //           5
                    "\tendm", //             6
                    "start\tlda #0", //      7  -> $1000
                    "\tadd1", //             8
                    "\tadd1", //             9
                    "; comment", //          10 -> no code
                    "\trts", //              11 -> $1008
                ).joinToString("\n", postfix = "\n"),
            )
        }
        assertEquals(0, CapturingProcessHandler(DasmCommandLine.build(dasm.path, main, null, "")).runProcess(60_000).exitCode)

        val vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(main)!!
        WriteAction.runAndWait<Throwable> {
            for (line in listOf(3, 6, 9, 10)) manager.addLineBreakpoint(type, vf.url, line, null)
        }
        val fakeVice = File(dir, "xplus4.exe").apply { writeText("") }
        val configuration = (ConfigurationTypeUtil.findConfigurationType(DasmRunConfigurationType::class.java).configurationFactories[0]
            .createTemplateConfiguration(project) as DasmRunConfiguration).apply {
            mainFile = main.path
            emulator = DasmEmulator.VICE
            emulatorPath = fakeVice.path
            monitorCommands = "chis 10"
        }

        val notes = mutableListOf<String>()
        assertNotNull(DasmRunState.emulatorToStart(configuration, exitCode = 0, notes = notes))
        val files = DasmEmulatorLaunch.viceFiles(main)
        assertEquals(
            listOf("ll \"${files.labels.absolutePath}\"", "break \$1002", "break \$1005", "break \$1000", "break \$1008", "chis 10"),
            files.commands.readText().trimEnd().lines(),
        )
        assertTrue(notes.toString(), notes.any { it.contains("main.asm:10 has no code") })
        assertTrue(notes.toString(), notes.any { it.startsWith("3 breakpoint(s) sent to VICE (4 address(es))") })
    }

    fun testDisabledBreakpointsAreNotSent() {
        val file = myFixture.configureByText("main.asm", "start   lda #0\n").virtualFile
        WriteAction.runAndWait<Throwable> { manager.addLineBreakpoint(type, file.url, 0, null).isEnabled = false }
        assertEquals(emptyList<DasmBreakpoints.Location>(), DasmBreakpoints.enabled(project))
    }
}
