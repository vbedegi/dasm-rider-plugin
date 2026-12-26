package org.dasm.debug.memory

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project

/** What the user set in the Memory tab, per project (workspace.xml, so not shared through version control). */
@Service(Service.Level.PROJECT)
@State(name = "DasmMemoryView", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class DasmMemorySettings : SimplePersistentStateComponent<DasmMemorySettings.Values>(Values()) {
    class Values : BaseState() {
        /** Title of the view shown last. */
        var view by string("")

        var hexAddress by string("")
        var hexBank by string("cpu")

        var charsetFollowTed by property(true)

        /** The user's own address (as typed) and mode, used when not following the TED. */
        var charsetAddress by string("")
        var charsetMulticolor by property(false)

        var charsetZoom by property(3)
        var charsetColumns by property(16)
        var charsetRows by property(16)
        var charsetGaps by property(true)
        var charsetOrder by enum(DasmCharsetOrder.ROWS)
    }

    companion object {
        fun getInstance(project: Project): DasmMemorySettings = project.service()
    }
}
