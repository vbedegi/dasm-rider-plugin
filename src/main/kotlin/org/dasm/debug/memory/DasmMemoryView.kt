package org.dasm.debug.memory

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import org.dasm.debug.DasmAccess
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.util.BitSet
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

/** What the Memory tab needs from the debugger. */
interface DasmMemorySource {
    /** Reads [start]..[end] (inclusive) of [bank] while the program is stopped; [callback] may come on any thread. */
    fun read(start: Int, end: Int, bank: String, callback: (Result<ByteArray>) -> Unit)

    /** The address of a watch expression (`charset00`, `screen+40`, `$0c00`); throws IllegalArgumentException. */
    fun address(expression: String): Int

    /** Adds a memory watchpoint for [start] and [length] bytes; called on the EDT. */
    fun addWatchpoint(start: Int, length: Int, access: DasmAccess)
}

/**
 * The Memory tab of a dasm debug session: a hex view of a whole bank with the bytes changed since
 * the previous stop highlighted, and a character set view. Filled at every stop ([stopped]); while the program runs
 * it keeps the last stop's data ([running]). Call from any thread.
 */
class DasmMemoryView(private val source: DasmMemorySource) : JPanel(BorderLayout()) {
    private val hex = HexPanel()
    private val charset = CharsetPanel()
    private var stopped = false

    init {
        val tabs = JBTabbedPane()
        tabs.addTab("Hex", hex)
        tabs.addTab("Charset", charset)
        add(tabs, BorderLayout.CENTER)
    }

    fun stopped() = onEdt {
        stopped = true
        hex.refresh()
        charset.refresh()
    }

    fun running() = onEdt {
        stopped = false
        hex.status("Running: values from the last stop")
        charset.status("Running: values from the last stop")
    }

    private fun onEdt(block: () -> Unit) = ApplicationManager.getApplication().invokeLater(block)

    private fun monospaced(): Font = EditorColorsManager.getInstance().globalScheme.getFont(EditorFontType.PLAIN)

    private fun toolbar(vararg components: JComponent) = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), JBUI.scale(2))).apply {
        components.forEach { add(it) }
    }

    // ---------------------------------------------------------------- hex

    private inner class HexPanel : JPanel(BorderLayout()) {
        private val address = JBTextField(14).apply { toolTipText = "Address or symbol, e.g. \$0c00, charset00, screen+40 (Enter)" }
        private val bank = ComboBox(arrayOf("cpu", "ram", "rom", "io")).apply { toolTipText = "cpu: what the CPU sees" }
        private val statusLabel = JBLabel()
        private var snapshot: DasmMemorySnapshot? = null
        private var changed = BitSet()

        private val rows = 0x10000 / DasmHexText.BYTES_PER_ROW
        private val model = object : AbstractTableModel() {
            override fun getRowCount() = rows
            override fun getColumnCount() = DasmHexText.BYTES_PER_ROW + 2
            override fun getColumnName(column: Int) = when (column) {
                0 -> "Address"
                DasmHexText.BYTES_PER_ROW + 1 -> "Text"
                else -> "%x".format(column - 1)
            }

            override fun getValueAt(row: Int, column: Int): String {
                val s = snapshot ?: return if (column == 0) DasmHexText.address(row) else ""
                val start = row * DasmHexText.BYTES_PER_ROW
                return when (column) {
                    0 -> DasmHexText.address(row)
                    DasmHexText.BYTES_PER_ROW + 1 -> DasmHexText.text(s.bytes, start)
                    else -> DasmHexText.byte(s[start + column - 1])
                }
            }
        }

        private val table = JBTable(model).apply {
            font = monospaced()
            autoResizeMode = JTable.AUTO_RESIZE_OFF
            setShowGrid(false)
            tableHeader.reorderingAllowed = false
            cellSelectionEnabled = true
            val renderer = object : DefaultTableCellRenderer() {
                override fun getTableCellRendererComponent(t: JTable, value: Any?, selected: Boolean, focus: Boolean, row: Int, column: Int): Component {
                    super.getTableCellRendererComponent(t, value, selected, focus, row, column)
                    font = t.font
                    val isByte = column in 1..DasmHexText.BYTES_PER_ROW
                    val hot = isByte && changed[row * DasmHexText.BYTES_PER_ROW + column - 1]
                    if (!selected) {
                        background = if (hot) CHANGED else t.background
                        foreground = if (column == 0) JBColor.GRAY else t.foreground
                    }
                    if (hot) font = font.deriveFont(Font.BOLD)
                    horizontalAlignment = if (isByte) CENTER else LEFT
                    return this
                }
            }
            setDefaultRenderer(Any::class.java, renderer)
            val fm = getFontMetrics(font)
            columnModel.getColumn(0).preferredWidth = fm.stringWidth("\$ffff") + JBUI.scale(16)
            for (c in 1..DasmHexText.BYTES_PER_ROW) columnModel.getColumn(c).preferredWidth = fm.stringWidth("ff") + JBUI.scale(10)
            columnModel.getColumn(DasmHexText.BYTES_PER_ROW + 1).preferredWidth = fm.stringWidth("W".repeat(DasmHexText.BYTES_PER_ROW)) + JBUI.scale(16)
        }

        init {
            add(toolbar(JBLabel("Address:"), address, JBLabel("Bank:"), bank, statusLabel), BorderLayout.NORTH)
            add(JBScrollPane(table), BorderLayout.CENTER)
            address.addActionListener { jump() }
            bank.addActionListener { refresh() }
            table.componentPopupMenu = JPopupMenu().apply {
                for ((label, access) in listOf("Stop on Write" to DasmAccess.WRITE, "Stop on Read" to DasmAccess.READ, "Stop on Read or Write" to DasmAccess.ANY)) {
                    add(JMenuItem(label).apply { addActionListener { watchSelection(access) } })
                }
            }
            statusLabel.foreground = JBColor.GRAY
            status("Not stopped yet")
        }

        fun status(text: String) {
            statusLabel.text = text
        }

        fun refresh() {
            if (!stopped) return
            val name = bank.item ?: return
            status("Reading…")
            source.read(0, 0xffff, name) { result ->
                onEdt {
                    result.onSuccess { bytes ->
                        val previous = snapshot
                        val now = DasmMemorySnapshot(name, bytes)
                        snapshot = now
                        changed = now.changedSince(previous)
                        model.fireTableRowsUpdated(0, rows - 1)
                        status(if (changed.isEmpty) "" else "${changed.cardinality()} byte(s) changed since the previous stop")
                    }.onFailure { status(it.message ?: it.toString()) }
                }
            }
        }

        /** A watchpoint over the selected bytes (from the first to the last selected cell). */
        private fun watchSelection(access: DasmAccess) {
            val rowsSel = table.selectedRows
            val cols = table.selectedColumns.filter { it in 1..DasmHexText.BYTES_PER_ROW }
            if (rowsSel.isEmpty() || cols.isEmpty()) return status("Select bytes first")
            val start = rowsSel.min() * DasmHexText.BYTES_PER_ROW + cols.min() - 1
            val end = rowsSel.max() * DasmHexText.BYTES_PER_ROW + cols.max() - 1
            source.addWatchpoint(start, end - start + 1, access)
            status("Watchpoint added: $%04x%s (%s)".format(start, if (end > start) "-$%04x".format(end) else "", access.label))
        }

        private fun jump() {
            val target = try {
                source.address(address.text)
            } catch (e: IllegalArgumentException) {
                return status(e.message ?: "Bad address")
            }
            val row = target / DasmHexText.BYTES_PER_ROW
            table.changeSelection(row, target % DasmHexText.BYTES_PER_ROW + 1, false, false)
            table.scrollRectToVisible(table.getCellRect(minOf(row + 8, rows - 1), 0, true))
            table.scrollRectToVisible(table.getCellRect(row, 0, true))
            status("$%04x".format(target))
        }
    }

    // ---------------------------------------------------------------- charset

    private inner class CharsetPanel : JPanel(BorderLayout()) {
        private val address = JBTextField(14).apply { toolTipText = "Address of the character set (2 KB), e.g. \$2000 or charset00 (Enter)" }
        private val followTed = JBCheckBox("Follow TED", true).apply { toolTipText = "Use the character set the TED shows (\$ff13, \$ff12, \$ff07)" }
        private val multicolor = JBCheckBox("Multicolor")
        private val zoom = ComboBox(arrayOf(1, 2, 3, 4)).apply { selectedItem = 3 }
        private val statusLabel = JBLabel()
        private var bytes: ByteArray? = null
        private var base = 0
        private var image: BufferedImage? = null

        private val canvas = object : JComponent() {
            init {
                toolTipText = ""
            }

            override fun paintComponent(g: Graphics) {
                image?.let { g.drawImage(it, 0, 0, null) }
            }

            override fun getPreferredSize(): Dimension = image?.let { Dimension(it.width, it.height) } ?: Dimension(0, 0)

            override fun getToolTipText(event: MouseEvent): String? {
                val code = DasmCharset.glyphAt(event.x, event.y, zoom.item ?: 1) ?: return null
                return "char $%02x (%d) at $%04x".format(code, code, (base + code * 8) and 0xffff)
            }
        }

        init {
            add(toolbar(JBLabel("Address:"), address, followTed, multicolor, JBLabel("Zoom:"), zoom, statusLabel), BorderLayout.NORTH)
            add(JBScrollPane(canvas), BorderLayout.CENTER)
            statusLabel.foreground = JBColor.GRAY
            address.addActionListener { refresh() }
            followTed.addActionListener { syncFollow(); refresh() }
            multicolor.addActionListener { redraw() }
            zoom.addActionListener { redraw() }
            syncFollow()
            status("Not stopped yet")
        }

        fun status(text: String) {
            statusLabel.text = text
        }

        private fun syncFollow() {
            address.isEnabled = !followTed.isSelected
            multicolor.isEnabled = !followTed.isSelected
        }

        fun refresh() {
            if (!stopped) return
            if (followTed.isSelected) {
                source.read(0xff07, 0xff13, "cpu") { result ->
                    result.onSuccess { regs ->
                        val ted = DasmCharset.ted(regs[0].toInt() and 0xff, regs[0x0b].toInt() and 0xff, regs[0x0c].toInt() and 0xff)
                        onEdt {
                            address.text = "$%04x".format(ted.address)
                            multicolor.isSelected = ted.multicolor
                        }
                        read(ted.address, if (ted.inRom) "rom" else "cpu")
                    }.onFailure { e -> onEdt { status(e.message ?: e.toString()) } }
                }
            } else {
                val start = try {
                    source.address(address.text)
                } catch (e: IllegalArgumentException) {
                    return status(e.message ?: "Bad address")
                }
                read(start, "cpu")
            }
        }

        private fun read(start: Int, bank: String) {
            val end = minOf(start + DasmCharset.SIZE - 1, 0xffff)
            source.read(start, end, bank) { result ->
                onEdt {
                    result.onSuccess {
                        bytes = it
                        base = start
                        redraw()
                        status("$%04x-$%04x%s".format(start, end, if (bank == "rom") " (ROM)" else ""))
                    }.onFailure { status(it.message ?: it.toString()) }
                }
            }
        }

        private fun redraw() {
            val b = bytes ?: return
            image = DasmCharset.render(b, multicolor.isSelected, zoom.item ?: 1)
            canvas.revalidate()
            canvas.repaint()
        }
    }

    private companion object {
        val CHANGED = JBColor(0xffe08a, 0x6b5a1e)
    }
}
