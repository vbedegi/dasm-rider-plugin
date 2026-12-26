package org.dasm.debug.memory

import java.awt.image.BufferedImage
import java.util.BitSet

/** 64 KB of one memory bank, read at one stop. */
class DasmMemorySnapshot(val bank: String, val bytes: ByteArray) {
    operator fun get(address: Int): Int = bytes[address].toInt() and 0xff

    /** Addresses whose byte differs from [previous] (nothing if [previous] is another bank or missing). */
    fun changedSince(previous: DasmMemorySnapshot?): BitSet {
        val changed = BitSet(bytes.size)
        if (previous == null || previous.bank != bank || previous.bytes.size != bytes.size) return changed
        for (i in bytes.indices) if (bytes[i] != previous.bytes[i]) changed.set(i)
        return changed
    }
}

/** Text of the hex view. */
object DasmHexText {
    const val BYTES_PER_ROW = 16

    fun address(row: Int): String = "$%04x".format(row * BYTES_PER_ROW)

    fun byte(value: Int): String = "%02x".format(value)

    /** The text column: printable ASCII as is, anything else as a dot. */
    fun text(bytes: ByteArray, start: Int, count: Int = BYTES_PER_ROW): String = buildString {
        for (i in start until minOf(start + count, bytes.size)) {
            val b = bytes[i].toInt() and 0xff
            append(if (b in 0x20..0x7e) b.toChar() else '.')
        }
    }
}

/** Which way the character codes run in the grid. */
enum class DasmCharsetOrder(private val label: String) {
    ROWS("Rows"), COLUMNS("Columns");

    override fun toString() = label
}

/**
 * The charset view's grid: 8 bytes per cell from the view's address on. 16 × 16 is a character set, 40 × 25 by rows
 * a whole C64 / Plus/4 bitmap.
 */
data class DasmCharsetGrid(val columns: Int = 16, val rows: Int = 16, val order: DasmCharsetOrder = DasmCharsetOrder.ROWS) {
    /** The columns and rows that can have data: only these are drawn, so a huge grid doesn't make a huge image. */
    val usedColumns: Int get() = if (order == DasmCharsetOrder.ROWS) columns else minOf(columns, (MAX_CELLS + rows - 1) / rows)
    val usedRows: Int get() = if (order == DasmCharsetOrder.COLUMNS) rows else minOf(rows, (MAX_CELLS + columns - 1) / columns)

    /** The memory the grid shows, in bytes. */
    val bytes: Int get() = minOf(columns * rows, MAX_CELLS) * 8

    /** The number of the character in a cell, or null beyond 64 KB / outside. */
    fun code(column: Int, row: Int): Int? {
        if (column !in 0 until columns || row !in 0 until rows) return null
        val code = if (order == DasmCharsetOrder.ROWS) row * columns + column else column * rows + row
        return code.takeIf { it < MAX_CELLS }
    }

    /** The last address shown from [start] on: the memory ends at `$ffff`. */
    fun end(start: Int): Int = minOf(start + bytes - 1, 0xffff)

    /** What character number [code] is, with the view starting at [base]; null past the end of the memory. */
    fun describe(code: Int, base: Int): String? {
        val address = base + code * 8
        if (address > 0xffff) return null
        if (code < 256) return "char $%02x (%d) at $%04x".format(code, code, address)
        val column = if (order == DasmCharsetOrder.ROWS) code % columns else code / rows
        val row = if (order == DasmCharsetOrder.ROWS) code / columns else code % rows
        return "cell %d (column %d, row %d) at $%04x".format(code, column, row, address)
    }

    companion object {
        /** Largest number of columns / rows. */
        const val MAX_SIDE = 256

        /** 64 KB. */
        const val MAX_CELLS = 0x10000 / 8
    }
}

/** Character set rendering, and where the TED takes its character set from. */
object DasmCharset {

    /** Hires: background, foreground. Multicolor: bit pairs 00, 01, 10, 11. */
    private val HIRES = intArrayOf(0x000000, 0xffffff)
    private val MULTICOLOR = intArrayOf(0x000000, 0x606060, 0xb0b0b0, 0xffffff)

    /** Where the TED fetches characters from, decoded from its registers. */
    data class TedCharset(val address: Int, val multicolor: Boolean, val inRom: Boolean)

    /** From `$ff07` (bit 4: multicolor), `$ff12` (bit 2: fetch from ROM), `$ff13` (bits 7-2: address bits 15-10). */
    fun ted(ff07: Int, ff12: Int, ff13: Int) = TedCharset((ff13 and 0xfc) shl 8, ff07 and 0x10 != 0, ff12 and 0x04 != 0)

    /** The colour (RGB) of pixel [x] (0-7) in a glyph row [row]: multicolor pixels are two bits, drawn two wide. */
    fun pixel(row: Int, x: Int, multicolor: Boolean): Int = if (multicolor) {
        MULTICOLOR[(row shr (6 - (x and 6))) and 3]
    } else {
        HIRES[(row shr (7 - x)) and 1]
    }

    /** The glyphs of [bytes] (8 bytes each) laid out by [grid], each pixel [zoom]×[zoom], with a line between if [gaps]; cells past the end of [bytes] stay empty. */
    fun render(bytes: ByteArray, multicolor: Boolean, zoom: Int, grid: DasmCharsetGrid = DasmCharsetGrid(), gaps: Boolean = true): BufferedImage {
        val gap = if (gaps) 1 else 0
        val cell = 8 * zoom + gap
        val image = BufferedImage(grid.usedColumns * cell + gap, grid.usedRows * cell + gap, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = java.awt.Color(0x404040)
        g.fillRect(0, 0, image.width, image.height)
        g.dispose()
        for (cy in 0 until grid.usedRows) for (cx in 0 until grid.usedColumns) {
            val c = grid.code(cx, cy) ?: continue
            if (c * 8 >= bytes.size) continue
            val left = gap + cx * cell
            val top = gap + cy * cell
            for (y in 0 until 8) {
                val row = bytes.getOrElse(c * 8 + y) { 0 }.toInt() and 0xff
                for (x in 0 until 8) {
                    val rgb = pixel(row, x, multicolor)
                    for (dy in 0 until zoom) for (dx in 0 until zoom) image.setRGB(left + x * zoom + dx, top + y * zoom + dy, rgb)
                }
            }
        }
        return image
    }

    /** The character code at image point ([x], [y]), or null between glyphs / in an empty cell / outside. */
    fun glyphAt(x: Int, y: Int, zoom: Int, grid: DasmCharsetGrid = DasmCharsetGrid(), gaps: Boolean = true): Int? {
        val gap = if (gaps) 1 else 0
        val cell = 8 * zoom + gap
        val cx = (x - gap).floorDiv(cell)
        val cy = (y - gap).floorDiv(cell)
        if ((x - gap) % cell >= 8 * zoom || (y - gap) % cell >= 8 * zoom) return null
        return grid.code(cx, cy)
    }
}
