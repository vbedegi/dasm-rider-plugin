package org.dasm.debug

import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.GenericProgramRunner
import com.intellij.execution.ui.RunContentDescriptor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.xdebugger.XDebugProcess
import com.intellij.xdebugger.XDebugProcessStarter
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager
import org.dasm.run.DasmErrorFilter
import org.dasm.run.DasmRunConfiguration

/** Debug (Shift+F9) for dasm run configurations: builds, then runs a [DasmDebugProcess] session. */
class DasmDebugRunner : GenericProgramRunner<RunnerSettings>() {
    override fun getRunnerId(): String = "DasmDebugRunner"

    override fun canRun(executorId: String, profile: RunProfile): Boolean =
        executorId == DefaultDebugExecutor.EXECUTOR_ID && profile is DasmRunConfiguration

    override fun doExecute(state: RunProfileState, environment: ExecutionEnvironment): RunContentDescriptor {
        FileDocumentManager.getInstance().saveAllDocuments()
        val configuration = environment.runProfile as DasmRunConfiguration
        val build = configuration.commandLine()
        val handler = DasmDebugProcessHandler(build, configuration)
        val console = TextConsoleBuilderFactory.getInstance().createBuilder(environment.project)
            .filters(DasmErrorFilter(environment.project, build.workDirectory))
            .console
        console.attachToProcess(handler)
        return XDebuggerManager.getInstance(environment.project).startSession(environment, object : XDebugProcessStarter() {
            override fun start(session: XDebugSession): XDebugProcess = DasmDebugProcess(session, handler, console, configuration)
        }).runContentDescriptor
    }
}
