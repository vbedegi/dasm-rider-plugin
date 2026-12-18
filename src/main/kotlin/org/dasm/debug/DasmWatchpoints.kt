package org.dasm.debug

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.breakpoints.XBreakpoint
import com.intellij.xdebugger.breakpoints.XBreakpointProperties
import com.intellij.xdebugger.breakpoints.XBreakpointType
import com.intellij.xdebugger.breakpoints.ui.XBreakpointCustomPropertiesPanel
import org.dasm.debug.vice.ViceMonitorClient
import javax.swing.Icon
import javax.swing.JComponent

/** What a watchpoint stops on; [operation] is VICE's checkpoint operation. */
enum class DasmAccess(val label: String, val operation: Int) {
    WRITE("write", ViceMonitorClient.OP_STORE),
    READ("read", ViceMonitorClient.OP_LOAD),
    ANY("read or write", ViceMonitorClient.OP_LOAD or ViceMonitorClient.OP_STORE),
    ;

    override fun toString() = label
}

/** A watchpoint's address expression (as in watches: `$d0`, `screen+40`, `charset00,2048`) and access. */
class DasmWatchpointProperties : XBreakpointProperties<DasmWatchpointProperties>() {
    var expression: String = ""
    var access: DasmAccess = DasmAccess.WRITE

    override fun getState() = this

    override fun loadState(state: DasmWatchpointProperties) {
        expression = state.expression
        access = state.access
    }
}

typealias DasmWatchpoint = XBreakpoint<DasmWatchpointProperties>

/**
 * Memory watchpoints: stop when an address range is written or read, through VICE store / load
 * checkpoints. Added in the Breakpoints dialog or from the Memory tab; only active in a dasm debug session.
 */
class DasmWatchpointType : XBreakpointType<DasmWatchpoint, DasmWatchpointProperties>(ID, "dasm Memory Watchpoints (VICE)") {
    override fun createProperties() = DasmWatchpointProperties()

    override fun getDisplayText(breakpoint: DasmWatchpoint): String = describe(breakpoint.properties)

    override fun isAddBreakpointButtonVisible() = true

    override fun addBreakpoint(project: Project, parentComponent: JComponent?): DasmWatchpoint? {
        val dialog = Dialog(project)
        if (!dialog.showAndGet()) return null
        return add(project, dialog.expression.text.trim(), dialog.access.item ?: DasmAccess.WRITE)
    }

    override fun createCustomPropertiesPanel(project: Project): XBreakpointCustomPropertiesPanel<DasmWatchpoint> = PropertiesPanel()

    override fun getEnabledIcon(): Icon = AllIcons.Debugger.Db_field_breakpoint

    override fun getDisabledIcon(): Icon = AllIcons.Debugger.Db_disabled_field_breakpoint

    override fun getInactiveDependentIcon(): Icon = AllIcons.Debugger.Db_dep_field_breakpoint

    override fun getMutedEnabledIcon(): Icon = AllIcons.Debugger.Db_muted_field_breakpoint

    override fun getMutedDisabledIcon(): Icon = AllIcons.Debugger.Db_muted_disabled_field_breakpoint

    override fun getSuspendNoneIcon(): Icon = AllIcons.Debugger.Db_no_suspend_field_breakpoint

    private class Dialog(project: Project) : DialogWrapper(project) {
        val expression = JBTextField(20)
        val access = ComboBox(DasmAccess.entries.toTypedArray())

        init {
            title = "Add Memory Watchpoint"
            init()
        }

        override fun createCenterPanel(): JComponent = form(expression, access)

        override fun getPreferredFocusedComponent() = expression

        override fun doValidate() =
            if (expression.text.isBlank()) com.intellij.openapi.ui.ValidationInfo("Enter an address, e.g. \$d0 or charset00,2048", expression) else null
    }

    private class PropertiesPanel : XBreakpointCustomPropertiesPanel<DasmWatchpoint>() {
        private val expression = JBTextField(20)
        private val access = ComboBox(DasmAccess.entries.toTypedArray())
        private val panel = form(expression, access)

        override fun getComponent(): JComponent = panel

        override fun saveTo(breakpoint: DasmWatchpoint) {
            breakpoint.properties.expression = expression.text.trim()
            breakpoint.properties.access = access.item ?: DasmAccess.WRITE
        }

        override fun loadFrom(breakpoint: DasmWatchpoint) {
            expression.text = breakpoint.properties.expression
            access.item = breakpoint.properties.access
        }
    }

    companion object {
        const val ID = "dasm-vice-watchpoint"

        fun describe(p: DasmWatchpointProperties) = "${p.expression} (${p.access.label})"

        private fun form(expression: JBTextField, access: ComboBox<DasmAccess>): JComponent = FormBuilder.createFormBuilder()
            .addLabeledComponent("Address:", expression)
            .addTooltip("As in watches: \$d0, screen+40, charset00,2048 (address, length)")
            .addLabeledComponent("Stop on:", access)
            .panel

        /** Adds a watchpoint to [project] (from the dialog or the Memory tab); call on the EDT. */
        fun add(project: Project, expression: String, access: DasmAccess): DasmWatchpoint? {
            val type = EXTENSION_POINT_NAME.findExtension(DasmWatchpointType::class.java) ?: return null
            val properties = DasmWatchpointProperties().also {
                it.expression = expression
                it.access = access
            }
            return WriteAction.compute<DasmWatchpoint, RuntimeException> {
                XDebuggerManager.getInstance(project).breakpointManager.addBreakpoint(type, properties)
            }
        }
    }
}

/** Finding the instruction that did a watched access. */
object DasmAccessors {
    /**
     * VICE stops after the accessing instruction; the instruction that ends right before [pc] is the one: a code
     * start ([isCodeStart]) 1-3 bytes before whose opcode length (from [before], the 3 bytes at pc-3..pc-1) reaches
     * [pc], and that accesses memory and goes on to the next instruction ([accessesAndFallsThrough]). Null if there
     * is none: JSR / interrupt stack pushes stop at their target (the instruction before it in memory is unrelated),
     * code outside the listing.
     */
    fun accessor(pc: Int, before: ByteArray, isCodeStart: (Int) -> Boolean): Int? {
        for (length in 1..3) {
            val start = pc - length
            if (start < 0 || !isCodeStart(start)) continue
            val opcode = before[3 - length].toInt() and 0xff
            if (opcodeLength(opcode) == length) return start.takeIf { accessesAndFallsThrough(opcode) }
        }
        return null
    }

    /**
     * The instruction reads or writes data memory (stack pushes / pulls included) and continues with the next one:
     * not jumps, branches, JSR / RTS / RTI / BRK, immediate or register-only instructions.
     */
    fun accessesAndFallsThrough(opcode: Int): Boolean {
        val low = opcode and 0x0f
        val odd = (opcode shr 4) % 2 == 1
        return when (low) {
            0x0, 0x2, 0xa -> false                              // branches, JSR/RTI/RTS/BRK, immediate, JAM; register ops
            0x8 -> opcode in setOf(0x08, 0x28, 0x48, 0x68)     // PHP PLP PHA PLA
            0x9, 0xb -> odd                                    // abs,y; even rows are immediate
            0xc -> opcode != 0x4c && opcode != 0x6c            // JMP
            else -> true                                       // (zp,x) (zp),y zp zp,x abs abs,x
        }
    }

    /** Instruction length of a 6502 opcode, undocumented ones included (JAM counts as 1). */
    fun opcodeLength(opcode: Int): Int {
        val low = opcode and 0x0f
        val high = opcode shr 4
        if (high % 2 == 1) return ODD_ROWS[low]
        return when (low) {
            0x0 -> when (opcode) {
                0x20 -> 3
                0x00, 0x40, 0x60 -> 1
                else -> 2
            }
            0x2 -> if (high >= 8) 2 else 1
            0x8, 0xa -> 1
            in 0xc..0xf -> 3
            else -> 2
        }
    }

    /** Lengths for opcodes $1x, $3x, … $fx (relative branch, (zp),y, zp,x, abs,y, abs,x). */
    private val ODD_ROWS = intArrayOf(2, 2, 1, 2, 2, 2, 2, 2, 1, 3, 1, 3, 3, 3, 3, 3)
}
