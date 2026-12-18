package org.dasm.debug

import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.ui.ColoredTextContainer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.xdebugger.XSourcePosition
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator
import com.intellij.xdebugger.frame.XCompositeNode
import com.intellij.xdebugger.frame.XExecutionStack
import com.intellij.xdebugger.frame.XStackFrame
import com.intellij.xdebugger.frame.XSuspendContext
import com.intellij.xdebugger.frame.XValue
import com.intellij.xdebugger.frame.XValueChildrenList
import com.intellij.xdebugger.frame.XValueNode
import com.intellij.xdebugger.frame.XValuePlace
import org.dasm.debug.vice.ViceMonitorClient

/** Registers and a little memory, read from VICE when it stops. */
class DasmMachineState(val registers: Map<String, Int>, val zeroPage: ByteArray, val stack: ByteArray) {
    companion object {
        /** Reads what the CPU sees (bank `cpu`): registers, $0000-$00ff, $0100-$01ff. */
        fun read(client: ViceMonitorClient) = DasmMachineState(
            client.registers(),
            client.readMemory(0x0000, 0x00ff, bank = 0),
            client.readMemory(0x0100, 0x01ff, bank = 0),
        )
    }
}

/** One frame: a source line (null if unknown), the address shown with it, and a note ("macro call", "JSR", …). */
class DasmFrameInfo(val position: XSourcePosition?, val address: Int, val note: String?)

/** A stop: [frames] innermost first (the current line, its macro call lines, then callers guessed from the stack). */
class DasmSuspendContext(frames: List<DasmFrameInfo>, state: DasmMachineState, evaluator: XDebuggerEvaluator) : XSuspendContext() {
    private val stack = DasmExecutionStack(frames.map { DasmStackFrame(it, state, evaluator) })
    override fun getActiveExecutionStack(): XExecutionStack = stack
    override fun getExecutionStacks(): Array<XExecutionStack> = arrayOf(stack)
}

private class DasmExecutionStack(private val frames: List<XStackFrame>) : XExecutionStack("6502") {
    override fun getTopFrame(): XStackFrame = frames.first()

    override fun computeStackFrames(firstFrameIndex: Int, container: XStackFrameContainer) {
        container.addStackFrames(if (firstFrameIndex < frames.size) frames.subList(firstFrameIndex, frames.size) else emptyList(), true)
    }
}

private class DasmStackFrame(
    private val info: DasmFrameInfo,
    private val state: DasmMachineState,
    private val evaluator: XDebuggerEvaluator,
) : XStackFrame() {
    override fun getSourcePosition(): XSourcePosition? = info.position

    override fun getEvaluator(): XDebuggerEvaluator = evaluator

    override fun customizePresentation(component: ColoredTextContainer) {
        val p = info.position
        component.append(if (p != null) "${p.file.name}:${p.line + 1}" else "(no source)", SimpleTextAttributes.REGULAR_ATTRIBUTES)
        component.append("  $%04x".format(info.address), SimpleTextAttributes.GRAYED_ATTRIBUTES)
        info.note?.let { component.append("  ($it)", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
        component.setIcon(AllIcons.Debugger.Frame)
    }

    override fun computeChildren(node: XCompositeNode) {
        val r = state.registers
        val list = XValueChildrenList()
        for (name in listOf("PC", "A", "X", "Y", "SP")) {
            val v = r[name] ?: continue
            list.add(name, TextValue(if (name == "PC") "$%04x".format(v) else "$%02x  (%d)".format(v, v)))
        }
        r["FL"]?.let { list.add("FL", TextValue("$%02x  %s".format(it, flags(it)))) }
        r["LIN"]?.let { list.add("raster line", TextValue("$%03x  (%d)".format(it, it))) }
        r["CYC"]?.let { list.add("cycle", TextValue(it.toString())) }
        val sp = r["SP"]
        if (sp != null) {
            val used = state.stack.copyOfRange((sp + 1).coerceAtMost(0x100), 0x100)
            list.add("stack", TextValue("${used.size} bytes", memoryRows(0x0100 + sp + 1, used)))
        }
        list.add("zero page", TextValue("\$00-\$ff", memoryRows(0x0000, state.zeroPage)))
        node.addChildren(list, true)
    }

    /** `NV-BDIZC` with a letter for each set flag, `.` for each clear one. */
    private fun flags(p: Int): String = "NV-BDIZC".mapIndexed { i, c -> if (c == '-' || p and (0x80 shr i) != 0) c else '.' }.joinToString("")
}

/** Hex rows of 16 bytes, named by their start address. */
internal fun memoryRows(start: Int, bytes: ByteArray): List<Pair<String, XValue>> =
    bytes.toList().chunked(16).mapIndexed { i, row ->
        "$%04x".format((start + i * 16) and 0xffff) to TextValue(row.joinToString(" ") { "%02x".format(it) })
    }

internal class TextValue(private val text: String, private val children: List<Pair<String, XValue>> = emptyList()) : XValue() {
    override fun computePresentation(node: XValueNode, place: XValuePlace) {
        node.setPresentation(null, null, text, children.isNotEmpty())
    }

    override fun computeChildren(node: XCompositeNode) {
        val list = XValueChildrenList()
        children.forEach { (name, value) -> list.add(name, value) }
        node.addChildren(list, true)
    }
}

/**
 * Watches, Evaluate and hover ([DasmWatch] syntax). [read] reads memory from VICE (asynchronously, on the
 * debugger's thread) and calls back with the bytes or an error.
 */
class DasmEvaluator(
    private val symbols: DasmSymbols?,
    private val pc: Int,
    private val read: (start: Int, end: Int, callback: (Result<ByteArray>) -> Unit) -> Unit,
) : XDebuggerEvaluator() {
    override fun evaluate(expression: String, callback: XEvaluationCallback, expressionPosition: XSourcePosition?) {
        val watch = try {
            DasmWatch.parse(expression) { symbols?.resolve(it, pc) }
        } catch (e: IllegalArgumentException) {
            callback.errorOccurred(e.message ?: "Can't evaluate")
            return
        }
        val end = (watch.address + (watch.length ?: 16) - 1).coerceAtMost(0xffff)
        read(watch.address, end) { result ->
            result.fold(
                { bytes -> callback.evaluated(watchValue(watch, bytes)) },
                { callback.errorOccurred(it.message ?: "Can't read memory") },
            )
        }
    }

    private fun watchValue(watch: DasmWatch, bytes: ByteArray): XValue {
        val a = watch.address
        val rows = memoryRows(a, bytes)
        if (watch.length != null) return TextValue("$%04x-$%04x  (%d bytes)".format(a, a + bytes.size - 1, bytes.size), rows)
        val b0 = bytes[0].toInt() and 0xff
        val word = if (bytes.size > 1) b0 or ((bytes[1].toInt() and 0xff) shl 8) else null
        val text = "$%04x:  $%02x (%d)".format(a, b0, b0) + (word?.let { "   word $%04x".format(it) } ?: "")
        return TextValue(text, rows)
    }

    /** Hover: a symbol under the mouse that the program defines, or an address number ([DasmHoverAddress]). */
    override fun getExpressionRangeAtOffset(project: Project, document: Document, offset: Int, sideEffectsAllowed: Boolean): TextRange? {
        val text = document.charsSequence
        if (offset !in text.indices) return null
        fun part(c: Char) = c.isLetterOrDigit() || c == '_' || c == '.' || c == '$'
        if (part(text[offset])) {
            var start = offset
            while (start > 0 && part(text[start - 1])) start--
            var end = offset
            while (end < text.length && part(text[end])) end++
            val word = text.subSequence(start, end).toString()
            if (symbols?.resolve(word, pc) != null) return TextRange(start, end)
        }
        val line = document.getLineNumber(offset)
        val lineStart = document.getLineStartOffset(line)
        val lineText = text.subSequence(lineStart, document.getLineEndOffset(line)).toString()
        val range = DasmHoverAddress.rangeAt(lineText, offset - lineStart) ?: return null
        return TextRange(lineStart + range.first, lineStart + range.last + 1)
    }
}
