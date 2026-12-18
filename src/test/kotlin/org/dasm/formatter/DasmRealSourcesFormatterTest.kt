package org.dasm.formatter

import junit.framework.TestCase
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Formatter checks on every real source in src/test/testData/real/. */
class DasmRealSourcesFormatterTest : TestCase() {
    private val options = DasmFormatOptions()

    private fun realFiles(): List<File> {
        val files = File(REAL_DIR).walkTopDown().filter { it.isFile && it.extension.lowercase() in setOf("asm", "inc") }.sorted().toList()
        assertTrue("no real dasm sources found", files.isNotEmpty())
        return files
    }

    private fun read(file: File) = file.readText().replace("\r\n", "\n")

    /**
     * A line that started in column 0 still does; an indented line is still indented.
     * Checked line for line, so with the long-label split off; the split is covered by the dasm binary test
     * and by DasmLineFormatterTest.
     */
    fun testColumnZeroInvariant() {
        val problems = mutableListOf<String>()
        val lineForLine = options.copy(splitLongLabels = false)
        for (file in realFiles()) {
            val before = read(file).split('\n')
            val after = DasmLineFormatter.format(read(file), lineForLine).split('\n')
            assertEquals("line count changed in $file", before.size, after.size)
            for (i in before.indices) {
                val b = before[i]
                val a = after[i]
                if (b.isBlank()) continue
                if (b[0].isWhitespace() != a[0].isWhitespace()) problems += "$file:${i + 1}: '$b' -> '$a'"
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    fun testIdempotent() {
        for (file in realFiles()) {
            val once = DasmLineFormatter.format(read(file), options)
            assertEquals("not idempotent: $file", once, DasmLineFormatter.format(once, options))
        }
    }

    /** Also with non-default settings (spaces, column 8, case changes). */
    fun testColumnZeroInvariantWithOtherSettings() {
        val other = OTHER.copy(splitLongLabels = false)
        for (file in realFiles()) {
            val before = read(file).split('\n')
            val after = DasmLineFormatter.format(read(file), other).split('\n')
            for (i in before.indices) {
                if (before[i].isBlank()) continue
                assertEquals("$file:${i + 1}", before[i][0].isWhitespace(), after[i][0].isWhitespace())
            }
        }
    }

    /**
     * The long-label split (instruction or macro call moved to the next line) keeps the binary identical.
     * The real sources have no such line, so this uses a small source of its own.
     */
    fun testLongLabelSplitKeepsBinary() {
        val dasm = listOfNotNull(System.getenv("DASM_EXE"), "C:\\util\\dasm.exe").map(::File).firstOrNull { it.isFile }
            ?: return println("dasm not found; skipping")
        val source = "\tprocessor 6502\n\torg \$1000\n\tmac add1\n\tclc\n\tadc #1\n\tendm\n" +
            "wait_for_frame_switch: lda #1\n\tbne wait_for_frame_switch\n" +
            "a_long_label_before_a_macro add1\n\tjmp a_long_label_before_a_macro\n"
        val formatted = DasmLineFormatter.format(source, options)
        assertTrue(formatted, formatted.contains("wait_for_frame_switch:\n\t\tlda #1"))
        assertTrue(formatted, formatted.contains("a_long_label_before_a_macro\n\t\tadd1"))

        val dir = Files.createTempDirectory("dasm-split").toFile()
        try {
            fun build(name: String, text: String): ByteArray {
                File(dir, "$name.asm").writeText(text)
                val p = ProcessBuilder(dasm.path, "$name.asm", "-o$name.prg").directory(dir).redirectErrorStream(true).start()
                val log = p.inputStream.bufferedReader().readText()
                assertTrue(p.waitFor(60, TimeUnit.SECONDS))
                assertEquals("dasm failed:\n$log", 0, p.exitValue())
                return File(dir, "$name.prg").readBytes()
            }
            assertTrue("binary differs after the split", build("before", source).contentEquals(build("after", formatted)))
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * Assembling with dasm before and after formatting gives byte-identical output.
     * Skipped when dasm is not available (set DASM_EXE, or install it as C:\util\dasm.exe).
     */
    fun testSameBinaryAfterFormatting() {
        val dasm = listOfNotNull(System.getenv("DASM_EXE"), "C:\\util\\dasm.exe").map(::File).firstOrNull { it.isFile }
        if (dasm == null) {
            println("dasm not found; skipping the binary comparison")
            return
        }
        for ((main, settings) in MAIN_FILES.flatMap { m -> listOf(m to options, m to OTHER) }) {
            val original = assemble(dasm, File(REAL_DIR)) { it }
            val formatted = assemble(dasm, File(REAL_DIR)) { DasmLineFormatter.format(it, settings) }
            assertTrue("dasm produced no output for $main", original.isNotEmpty())
            assertTrue("binary differs after formatting $main with $settings", original.contentEquals(formatted))
        }
    }

    /** Copies the real sources to a temp dir (transforming the text), assembles sample/main.asm, returns the binary. */
    private fun assemble(dasm: File, source: File, transform: (String) -> String): ByteArray {
        val dir = Files.createTempDirectory("dasm-fmt").toFile()
        try {
            source.walkTopDown().filter { it.isFile }.forEach { f ->
                val target = File(dir, f.relativeTo(source).path)
                target.parentFile.mkdirs()
                if (f.extension.lowercase() in setOf("asm", "inc")) target.writeText(org.dasm.RealSources.portable(transform(read(f)))) else f.copyTo(target)
            }
            val workDir = File(dir, "sample")
            val out = File(workDir, "out.prg")
            val process = ProcessBuilder(dasm.path, "main.asm", "-o${out.name}", "-v0", "-p4")
                .directory(workDir).redirectErrorStream(true).start()
            val log = process.inputStream.bufferedReader().readText()
            assertTrue("dasm timed out", process.waitFor(60, TimeUnit.SECONDS))
            assertEquals("dasm failed:\n$log", 0, process.exitValue())
            return out.readBytes()
        } finally {
            dir.deleteRecursively()
        }
    }

    companion object {
        const val REAL_DIR = "src/test/testData/real"
        private val MAIN_FILES = listOf("sample/main.asm")
        private val OTHER = DasmFormatOptions(mnemonicColumn = 8, useTabs = false, nestedIndent = 4, mnemonicCase = CaseStyle.UPPER, hexCase = CaseStyle.UPPER)
    }
}
