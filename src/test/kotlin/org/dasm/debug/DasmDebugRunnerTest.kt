package org.dasm.debug

import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ProgramRunner
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.dasm.run.DasmConfigurationFactory
import org.dasm.run.DasmRunConfiguration
import org.dasm.run.DasmRunConfigurationType

class DasmDebugRunnerTest : BasePlatformTestCase() {
    fun testDebugsOnlyDasmConfigurations() {
        val factory = DasmConfigurationFactory(DasmRunConfigurationType())
        val configuration = DasmRunConfiguration(project, factory, "dasm")
        val runner = DasmDebugRunner()
        assertTrue(runner.canRun(DefaultDebugExecutor.EXECUTOR_ID, configuration))
        assertFalse(runner.canRun(DefaultRunExecutor.EXECUTOR_ID, configuration))
    }

    fun testRegistered() {
        val factory = DasmConfigurationFactory(DasmRunConfigurationType())
        val configuration = DasmRunConfiguration(project, factory, "dasm")
        val runner = ProgramRunner.getRunner(DefaultDebugExecutor.EXECUTOR_ID, configuration)
        assertTrue("found $runner", runner is DasmDebugRunner)
    }
}
