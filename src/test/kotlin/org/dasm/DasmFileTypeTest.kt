package org.dasm

import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class DasmFileTypeTest : BasePlatformTestCase() {
    fun testRegisteredExtensionsMapToDasm() {
        for (ext in DasmFileType.EXTENSIONS) {
            assertSame("*.$ext", DasmFileType, FileTypeManager.getInstance().getFileTypeByExtension(ext))
        }
    }

    fun testFileOpensAsDasm() {
        val file = myFixture.configureByText("main.asm", "        processor 6502\nstart   lda #\$00\n")
        assertSame(DasmFileType, file.fileType)
        assertEquals(DasmLanguage, file.language)
    }

    fun testIdsDoNotClashWithMike42() {
        assertFalse(DasmLanguage.id == "6502 Assembly")
        assertFalse(DasmFileType.name == "6502 Assembly")
    }
}
