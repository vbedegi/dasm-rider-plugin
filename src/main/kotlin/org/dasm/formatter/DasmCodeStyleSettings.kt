package org.dasm.formatter

import com.intellij.application.options.CodeStyleAbstractConfigurable
import com.intellij.application.options.CodeStyleAbstractPanel
import com.intellij.application.options.IndentOptionsEditor
import com.intellij.application.options.TabbedLanguageCodeStylePanel
import com.intellij.lang.Language
import com.intellij.psi.PsiFile
import com.intellij.application.options.CodeStyle
import com.intellij.psi.codeStyle.CodeStyleConfigurable
import com.intellij.psi.codeStyle.CodeStyleSettings
import com.intellij.psi.codeStyle.CodeStyleSettingsCustomizable
import com.intellij.psi.codeStyle.CommonCodeStyleSettings
import com.intellij.psi.codeStyle.CustomCodeStyleSettings
import com.intellij.psi.codeStyle.LanguageCodeStyleSettingsProvider
import org.dasm.DasmLanguage

/** dasm-specific code style options. */
class DasmCodeStyleSettings(container: CodeStyleSettings) : CustomCodeStyleSettings("DasmCodeStyleSettings", container) {
    @JvmField var MNEMONIC_COLUMN: Int = 16
    @JvmField var NESTED_BLOCK_INDENT: Int = 2

    /** [CaseStyle] ordinal: 0 keep, 1 lower, 2 upper. */
    @JvmField var MNEMONIC_CASE: Int = 0
    @JvmField var HEX_DIGIT_CASE: Int = 0

    /** Move an instruction or macro call after a label that reaches the mnemonic column to the next line. */
    @JvmField var SPLIT_LONG_LABELS: Boolean = true

    companion object {
        /** Formatter options for [file] from its effective code style. */
        fun optionsFor(file: PsiFile): DasmFormatOptions {
            val settings = CodeStyle.getSettings(file)
            val custom = settings.getCustomSettings(DasmCodeStyleSettings::class.java)
            val indent = settings.getIndentOptions(file.fileType)
            return DasmFormatOptions(
                mnemonicColumn = custom.MNEMONIC_COLUMN.coerceAtLeast(1),
                useTabs = indent.USE_TAB_CHARACTER,
                tabSize = indent.TAB_SIZE.coerceAtLeast(1),
                nestedIndent = custom.NESTED_BLOCK_INDENT.coerceAtLeast(0),
                mnemonicCase = CaseStyle.entries.getOrElse(custom.MNEMONIC_CASE) { CaseStyle.KEEP },
                hexCase = CaseStyle.entries.getOrElse(custom.HEX_DIGIT_CASE) { CaseStyle.KEEP },
                splitLongLabels = custom.SPLIT_LONG_LABELS,
            )
        }
    }
}

class DasmLanguageCodeStyleSettingsProvider : LanguageCodeStyleSettingsProvider() {
    override fun getLanguage(): Language = DasmLanguage

    override fun createCustomSettings(settings: CodeStyleSettings): CustomCodeStyleSettings = DasmCodeStyleSettings(settings)

    override fun getConfigurableDisplayName(): String = "dasm"

    override fun customizeDefaults(commonSettings: CommonCodeStyleSettings, indentOptions: CommonCodeStyleSettings.IndentOptions) {
        indentOptions.USE_TAB_CHARACTER = true
        indentOptions.TAB_SIZE = 8
        indentOptions.INDENT_SIZE = 8
    }

    override fun getIndentOptionsEditor(): IndentOptionsEditor = IndentOptionsEditor()

    override fun customizeSettings(consumer: CodeStyleSettingsCustomizable, settingsType: SettingsType) {
        when (settingsType) {
            SettingsType.INDENT_SETTINGS -> consumer.showStandardOptions("USE_TAB_CHARACTER", "TAB_SIZE")
            SettingsType.WRAPPING_AND_BRACES_SETTINGS -> {
                val columns = (1..10).map { it * 4 }
                consumer.showCustomOption(
                    DasmCodeStyleSettings::class.java, "MNEMONIC_COLUMN", "Mnemonic / directive column", GROUP,
                    columns.map { it.toString() }.toTypedArray(), columns.toIntArray(),
                )
                val nested = intArrayOf(0, 1, 2, 4, 8)
                consumer.showCustomOption(
                    DasmCodeStyleSettings::class.java, "NESTED_BLOCK_INDENT", "Extra indent inside MAC / IF / REPEAT", GROUP,
                    nested.map { it.toString() }.toTypedArray(), nested,
                )
                val cases = arrayOf("Keep", "lowercase", "UPPERCASE")
                consumer.showCustomOption(
                    DasmCodeStyleSettings::class.java, "MNEMONIC_CASE", "Mnemonic case", GROUP, cases, intArrayOf(0, 1, 2),
                )
                consumer.showCustomOption(
                    DasmCodeStyleSettings::class.java, "HEX_DIGIT_CASE", "Hex digit case", GROUP, cases, intArrayOf(0, 1, 2),
                )
                consumer.showCustomOption(
                    DasmCodeStyleSettings::class.java, "SPLIT_LONG_LABELS",
                    "Move instruction after a long label to the next line", GROUP,
                )
            }
            else -> {}
        }
    }

    override fun getCodeSample(settingsType: SettingsType): String = SAMPLE

    override fun createConfigurable(baseSettings: CodeStyleSettings, modelSettings: CodeStyleSettings): CodeStyleConfigurable =
        object : CodeStyleAbstractConfigurable(baseSettings, modelSettings, configurableDisplayName) {
            override fun createPanel(settings: CodeStyleSettings): CodeStyleAbstractPanel =
                object : TabbedLanguageCodeStylePanel(DasmLanguage, currentSettings, settings) {
                    override fun initTabs(settings: CodeStyleSettings) {
                        addIndentOptionsTab(settings)
                        addWrappingAndBracesTab(settings)
                    }
                }
        }

    private companion object {
        const val GROUP = "Columns and case"

        val SAMPLE = """
            |        processor 6502
            |SCREEN = ${'$'}0C00
            |; full-line comment
            |        mac add16c
            |        clc
            |        lda {1}
            |        if {2} > 255
            |        ADC #>{2}
            |        endif
            |        endm
            |start:  LDA #${'$'}Ff       ; trailing comment
            |wait_for_frame_switch: lda frame
            |  sta SCREEN,x
            |.loop dex
            |        bne .loop
            |        repeat 4
            |        dc.b 0
            |        repend
            |        hex 1a2B
        """.trimMargin()
    }
}
