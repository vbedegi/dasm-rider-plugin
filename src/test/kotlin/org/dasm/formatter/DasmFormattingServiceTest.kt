package org.dasm.formatter

import com.intellij.application.options.CodeStyle
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Reformat Code in the IDE goes through DasmFormattingService and the dasm code style settings. */
class DasmFormattingServiceTest : BasePlatformTestCase() {
    private fun reformat() = WriteCommandAction.runWriteCommandAction(project) {
        CodeStyleManager.getInstance(project).reformat(myFixture.file)
    }

    fun testReformatFileWithDefaults() {
        myFixture.configureByText("main.asm", "start lda #0\n  if 1\n  nop\n  endif\n")
        reformat()
        myFixture.checkResult("start\t\tlda #0\n\t\tif 1\n\t\t  nop\n\t\tendif\n")
    }

    fun testLongLabelSplitInEditor() {
        myFixture.configureByText("main.asm", "start nop\nwait_for_frame_switch: lda frame\n  rts\n")
        reformat()
        myFixture.checkResult("start\t\tnop\nwait_for_frame_switch:\n\t\tlda frame\n\t\trts\n")
    }

    fun testReformatSelectionOnly() {
        myFixture.configureByText("main.asm", "a lda #1\n<selection>b lda #2</selection>\nc lda #3\n")
        WriteCommandAction.runWriteCommandAction(project) {
            val sel = myFixture.editor.selectionModel
            CodeStyleManager.getInstance(project).reformatText(myFixture.file, sel.selectionStart, sel.selectionEnd)
        }
        myFixture.checkResult("a lda #1\nb\t\tlda #2\nc lda #3\n")
    }

    fun testNonDefaultSettingsChangeOutput() {
        myFixture.configureByText("main.asm", "start lda #\$ff\n  nop\n")
        CodeStyle.runWithLocalSettings(project, CodeStyle.getSettings(project)) { settings ->
            val custom = settings.getCustomSettings(DasmCodeStyleSettings::class.java)
            custom.MNEMONIC_COLUMN = 8
            custom.MNEMONIC_CASE = CaseStyle.UPPER.ordinal
            custom.HEX_DIGIT_CASE = CaseStyle.UPPER.ordinal
            settings.getIndentOptions(org.dasm.DasmFileType).USE_TAB_CHARACTER = false
            reformat()
        }
        myFixture.checkResult("start   LDA #\$FF\n        NOP\n")
    }
}
