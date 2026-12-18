package org.dasm.formatter

import com.intellij.formatting.FormattingContext
import com.intellij.formatting.service.AbstractDocumentFormattingService
import com.intellij.formatting.service.FormattingService
import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import org.dasm.psi.DasmFile

/**
 * Reformat Code for dasm files: runs [DasmLineFormatter] on the document and replaces only what changed.
 */
class DasmFormattingService : AbstractDocumentFormattingService() {
    override fun getFeatures(): Set<FormattingService.Feature> = setOf(FormattingService.Feature.FORMAT_FRAGMENTS)

    override fun canFormat(file: PsiFile): Boolean = file is DasmFile

    override fun formatDocument(
        document: Document,
        formattingRanges: List<TextRange>,
        formattingContext: FormattingContext,
        canChangeWhiteSpaceOnly: Boolean,
        quickFormat: Boolean,
    ) {
        var options = DasmCodeStyleSettings.optionsFor(formattingContext.containingFile)
        if (canChangeWhiteSpaceOnly) options = options.copy(mnemonicCase = CaseStyle.KEEP, hexCase = CaseStyle.KEEP)

        val oldText = document.text
        val newText = DasmLineFormatter.format(oldText, options, formattingRanges)
        if (newText == oldText) return

        val oldLines = oldText.split('\n')
        val newLines = newText.split('\n')
        if (oldLines.size == newLines.size) {
            // Replace changed lines bottom-up, so carets and markers on untouched lines stay put.
            for (i in oldLines.indices.reversed()) {
                if (oldLines[i] == newLines[i]) continue
                val start = document.getLineStartOffset(i)
                document.replaceString(start, start + oldLines[i].length, newLines[i])
            }
            return
        }
        // A long label was split onto two lines: replace the block between the first and last differing line.
        val prefix = oldText.commonPrefixWith(newText).lastIndexOf('\n') + 1
        val oldRest = oldText.substring(prefix)
        val newRest = newText.substring(prefix)
        val tail = oldRest.commonSuffixWith(newRest)
        val suffix = tail.indexOf('\n').let { if (it < 0) 0 else tail.length - it }
        document.replaceString(prefix, oldText.length - suffix, newText.substring(prefix, newText.length - suffix))
    }
}
