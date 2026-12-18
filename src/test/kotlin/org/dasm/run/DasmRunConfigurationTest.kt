package org.dasm.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.filters.OpenFileHyperlinkInfo
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jdom.Element
import java.io.File
import java.nio.file.Files

class DasmRunConfigurationTest : BasePlatformTestCase() {
    private lateinit var dir: File

    override fun setUp() {
        super.setUp()
        dir = Files.createTempDirectory("dasm-rc").toFile()
    }

    override fun tearDown() {
        try {
            dir.deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    /** 0-based target line of a link; the platform may store it as an offset instead of a line. */
    private fun lineOf(descriptor: com.intellij.openapi.fileEditor.OpenFileDescriptor): Int {
        if (descriptor.line >= 0) return descriptor.line
        val document = com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(descriptor.file)!!
        return document.getLineNumber(descriptor.offset)
    }

    /** Runs [block], expects it to throw [T], returns the exception. */
    private inline fun <reified T : Throwable> expect(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("expected ${T::class.simpleName}, got $e", e)
        }
        throw AssertionError("expected ${T::class.simpleName}, nothing was thrown")
    }

    private fun newConfiguration(): DasmRunConfiguration {
        val factory = ConfigurationTypeUtil.findConfigurationType(DasmRunConfigurationType::class.java).configurationFactories[0]
        return factory.createTemplateConfiguration(project) as DasmRunConfiguration
    }

    fun testSettingsSurviveSaveAndLoad() {
        val original = newConfiguration().apply {
            mainFile = "E:/demo/v1.asm"
            dasmPath = "C:/util/dasm.exe"
            dasmOptions = "-v3 -p4 -Ddemo=0"
            workingDirectory = "E:/demo"
        }
        val element = Element("configuration")
        original.writeExternal(element)

        val loaded = newConfiguration()
        loaded.readExternal(element)
        assertEquals("E:/demo/v1.asm", loaded.mainFile)
        assertEquals("C:/util/dasm.exe", loaded.dasmPath)
        assertEquals("-v3 -p4 -Ddemo=0", loaded.dasmOptions)
        assertEquals("E:/demo", loaded.workingDirectory)
    }

    fun testMissingMainFileIsAClearError() {
        val configuration = newConfiguration().apply { mainFile = File(dir, "missing.asm").path }
        val error = expect<RuntimeConfigurationError> { configuration.checkConfiguration() }
        assertTrue(error.message!!, error.message!!.contains("not found"))
        expect<ExecutionException> { configuration.commandLine() }
    }

    fun testMissingDasmIsAClearError() {
        val main = File(dir, "v1.asm").apply { writeText("\tnop\n") }
        val configuration = newConfiguration().apply {
            mainFile = main.path
            dasmPath = File(dir, "nope/dasm.exe").path
        }
        val error = expect<RuntimeConfigurationError> { configuration.checkConfiguration() }
        assertTrue(error.message!!, error.message!!.contains("dasm not found"))
        val execError = expect<ExecutionException> { configuration.commandLine() }
        assertTrue(execError.message!!, execError.message!!.contains("dasm not found"))
    }

    fun testSuggestedName() {
        assertEquals("dasm v1.asm", newConfiguration().apply { mainFile = "E:/demo/v1.asm" }.suggestedName())
    }

    // --- console filter

    fun testErrorLineBecomesLink() {
        File(dir, "sub").mkdirs()
        val inc = File(dir, "sub/inc.asm").apply { writeText("\tlda (\n\tnop\n") }
        val filter = DasmErrorFilter(project, dir)
        val line = "sub/inc.asm:2: error: Illegal Addressing mode 'lda ('.\n"
        val result = filter.applyFilter(line, 100 + line.length)!!
        val item = result.resultItems.single()
        assertEquals(100, item.highlightStartOffset)
        assertEquals(100 + "sub/inc.asm:2".length, item.highlightEndOffset)
        val descriptor = (item.hyperlinkInfo as OpenFileHyperlinkInfo).descriptor!!
        assertEquals(inc.canonicalPath, File(descriptor.file.path).canonicalPath)
        assertEquals(1, lineOf(descriptor))
    }

    fun testAbsoluteWindowsPathBecomesLink() {
        val main = File(dir, "main.asm").apply { writeText("\tnop\n\tbogus\n") }
        val line = "${main.absolutePath}:2: error: Unknown Mnemonic 'bogus'."
        val item = DasmErrorFilter(project, dir).applyFilter(line, line.length)!!.resultItems.single()
        assertEquals(1, lineOf((item.hyperlinkInfo as OpenFileHyperlinkInfo).descriptor!!))
    }

    fun testOtherLinesAreNotLinks() {
        val filter = DasmErrorFilter(project, dir)
        for (line in listOf("nowhere                  0000 ????         (R )", "--- 2 Unresolved Symbols", "Fatal assembly error: Source is not resolvable.")) {
            assertNull(line, filter.applyFilter(line, line.length))
        }
        assertNull(filter.applyFilter("missing.asm:3: error: x", 24))
    }
}
