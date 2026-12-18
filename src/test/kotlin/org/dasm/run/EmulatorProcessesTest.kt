package org.dasm.run

import com.intellij.execution.configurations.GeneralCommandLine
import junit.framework.TestCase
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Regression test: VICE froze with a black screen when started from the plugin, because it writes ~12 KB of log
 * at startup into a stdout pipe nobody read. Emulators must be started with their output going to a file.
 */
class EmulatorProcessesTest : TestCase() {
    fun testChattyProcessDoesNotBlock() {
        val dir = Files.createTempDirectory("dasm-proc").toFile()
        try {
            val source = File(dir, "Chatty.java").apply {
                writeText(
                    "public class Chatty { public static void main(String[] a) {" +
                        " for (int i = 0; i < 5000; i++) System.out.println(\"line \" + i + \" of noisy emulator log output\");" +
                        " System.err.println(\"done\"); } }",
                )
            }
            val java = File(System.getProperty("java.home"), "bin/java").path
            val log = File(dir, "out.log")
            val process = EmulatorProcesses.start(GeneralCommandLine(java, source.path).withWorkDirectory(dir), log)
            assertTrue("process blocked on its output", process.waitFor(60, TimeUnit.SECONDS))
            val text = log.readText()
            assertTrue(text.length > 100_000)
            assertTrue(text.contains("done"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
