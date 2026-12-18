package org.dasm.navigation

import com.intellij.psi.PsiManager
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.dasm.psi.DasmFile
import org.dasm.psi.DasmMacroRef
import org.dasm.psi.DasmSymbolRef
import org.dasm.psi.impl.DasmFilePathMixin

/** Every symbol, macro and include path in src/test/testData/real/ must resolve. */
class DasmRealSourcesResolveTest : BasePlatformTestCase() {
    override fun getTestDataPath(): String = "src/test/testData"

    fun testEverythingResolves() {
        val root = myFixture.copyDirectoryToProject("real", "real")
        val files = mutableListOf<DasmFile>()
        com.intellij.openapi.vfs.VfsUtilCore.iterateChildrenRecursively(root, null) { vf ->
            (PsiManager.getInstance(project).findFile(vf) as? DasmFile)?.let { files += it }
            true
        }
        assertTrue("no real dasm sources found", files.size >= 3)

        val problems = mutableListOf<String>()
        val checked = mutableMapOf("symbol" to 0, "local" to 0, "macro" to 0, "path" to 0)
        for (file in files) {
            val text = file.text
            fun where(offset: Int) = "${file.virtualFile.path.substringAfter("/real/")}:${text.substring(0, offset).count { it == '\n' } + 1}"

            for (ref in PsiTreeUtil.findChildrenOfType(file, DasmSymbolRef::class.java)) {
                if (ref.text.lowercase() in REGISTERS) continue
                val reference = ref.reference as? PsiPolyVariantReference ?: continue
                checked.merge(if (ref.text.startsWith(".")) "local" else "symbol", 1, Int::plus)
                if (reference.multiResolve(false).isEmpty()) problems += "${where(ref.textOffset)}: symbol '${ref.text}'"
            }
            for (ref in PsiTreeUtil.findChildrenOfType(file, DasmMacroRef::class.java)) {
                checked.merge("macro", 1, Int::plus)
                if ((ref.reference as PsiPolyVariantReference).multiResolve(false).isEmpty()) {
                    problems += "${where(ref.textOffset)}: macro '${ref.text}'"
                }
            }
            for (path in PsiTreeUtil.findChildrenOfType(file, DasmFilePathMixin::class.java)) {
                checked.merge("path", 1, Int::plus)
                if (path.reference?.resolve() == null) problems += "${where(path.textOffset)}: path ${path.text}"
            }
        }
        println("DASM-RESOLVE-CHECKED $checked")
        // guard against the test silently checking nothing
        assertTrue("too few references checked: $checked", checked["symbol"]!! > 60 && checked["local"]!! > 5 && checked["macro"]!! > 10 && checked["path"]!! >= 4)
        val unexpected = problems.filter { p -> KNOWN_UNRESOLVED.none { p.contains(it) } }
        assertEmpty("unresolved:\n" + unexpected.joinToString("\n"), unexpected)
    }

    companion object {
        /** Register operands: `asl a`, `lda foo,x`, `lda (ptr),y`. */
        private val REGISTERS = setOf("a", "x", "y")

        /** Known exceptions (e.g. symbols defined on the dasm command line). */
        private val KNOWN_UNRESOLVED = emptyList<String>()
    }
}
