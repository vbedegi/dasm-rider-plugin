package org.dasm.editor

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class DasmCommenterTest : BasePlatformTestCase() {
    // Ctrl+/ moves the caret to the next line, so comment and uncomment are separate cases.
    fun testLineComment() {
        myFixture.configureByText("a.asm", "start   lda #1\n<caret>        sta \$d0\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("start   lda #1\n;        sta \$d0\n")
    }

    fun testLineUncomment() {
        myFixture.configureByText("a.asm", "start   lda #1\n<caret>;        sta \$d0\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("start   lda #1\n        sta \$d0\n")
    }

    fun testLineCommentOnSelection() {
        myFixture.configureByText("a.asm", "<selection>start   lda #1\n        sta \$d0\n</selection>")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult(";start   lda #1\n;        sta \$d0\n")
    }
}
