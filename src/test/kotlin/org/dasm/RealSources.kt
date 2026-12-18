package org.dasm

import com.intellij.openapi.util.SystemInfo
import java.io.File

/**
 * The real demo sources in `src/test/testData/real` for tests that run dasm. They include files with Windows
 * paths (`include "..\macros.inc"`), which dasm can't open elsewhere (CI runs on Linux): copies made off Windows
 * get `/` in INCLUDE / INCBIN / INCDIR paths. The sources themselves stay as written.
 */
object RealSources {
    const val DIR = "src/test/testData/real"

    private val PATH_DIRECTIVE = Regex("""(?im)^(\s*(?:\S+\s+)?\.?inc(?:lude|bin|dir)\s+")([^"]*)(")""")

    /** Copies the real sources to [dir]; [transform] is applied to the text of `.asm` / `.inc` files. */
    fun copyTo(dir: File, transform: (String) -> String = { it }) {
        val source = File(DIR)
        source.walkTopDown().filter { it.isFile }.forEach { f ->
            val target = File(dir, f.relativeTo(source).path)
            target.parentFile.mkdirs()
            if (f.extension.lowercase() in setOf("asm", "inc")) {
                target.writeText(portable(transform(f.readText(Charsets.ISO_8859_1))), Charsets.ISO_8859_1)
            } else {
                f.copyTo(target, overwrite = true)
            }
        }
    }

    /** [text] with `/` in INCLUDE / INCBIN / INCDIR paths when not on Windows. */
    fun portable(text: String): String =
        if (SystemInfo.isWindows) text
        else PATH_DIRECTIVE.replace(text) { m -> m.groupValues[1] + m.groupValues[2].replace('\\', '/') + m.groupValues[3] }
}
