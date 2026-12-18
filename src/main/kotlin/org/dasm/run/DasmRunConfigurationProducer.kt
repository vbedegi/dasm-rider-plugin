package org.dasm.run

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.openapi.util.Ref
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import org.dasm.psi.DasmFile

/** Right-click a `.asm` file → Run 'dasm <file>'. Include files (`.inc`) are not offered. */
class DasmRunConfigurationProducer : LazyRunConfigurationProducer<DasmRunConfiguration>() {
    override fun getConfigurationFactory(): ConfigurationFactory =
        ConfigurationTypeUtil.findConfigurationType(DasmRunConfigurationType::class.java).configurationFactories[0]

    private fun mainFile(context: ConfigurationContext): VirtualFile? {
        val file = context.location?.psiElement?.containingFile as? DasmFile ?: return null
        val vf = file.virtualFile ?: return null
        return vf.takeIf { it.isInLocalFileSystem && it.extension.equals("asm", ignoreCase = true) }
    }

    override fun setupConfigurationFromContext(
        configuration: DasmRunConfiguration,
        context: ConfigurationContext,
        sourceElement: Ref<PsiElement>,
    ): Boolean {
        val vf = mainFile(context) ?: return false
        configuration.mainFile = vf.path
        configuration.name = "dasm " + vf.name
        return true
    }

    override fun isConfigurationFromContext(configuration: DasmRunConfiguration, context: ConfigurationContext): Boolean {
        val vf = mainFile(context) ?: return false
        return configuration.mainFile == vf.path
    }
}
