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

/** Character set rendering, and where the TED takes its character set from. */
object DasmCharset {
    const val SIZE = 2048
    const val COLUMNS = 16
    private const val GAP = 1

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

    /** 256 glyphs from [bytes] (8 bytes each), [COLUMNS] per row, each pixel [zoom]×[zoom], with a gap between. */
    fun render(bytes: ByteArray, multicolor: Boolean, zoom: Int): BufferedImage {
        val cell = 8 * zoom + GAP
        val image = BufferedImage(COLUMNS * cell + GAP, COLUMNS * cell + GAP, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = java.awt.Color(0x404040)
        g.fillRect(0, 0, image.width, image.height)
        g.dispose()
        for (c in 0 until 256) {
            val left = GAP + (c % COLUMNS) * cell
            val top = GAP + (c / COLUMNS) * cell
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

    /** The character code at image point ([x], [y]), or null between glyphs / outside. */
    fun glyphAt(x: Int, y: Int, zoom: Int): Int? {
        val cell = 8 * zoom + GAP
        val cx = (x - GAP).floorDiv(cell)
        val cy = (y - GAP).floorDiv(cell)
        if (cx !in 0 until COLUMNS || cy !in 0 until COLUMNS) return null
        if ((x - GAP) % cell >= 8 * zoom || (y - GAP) % cell >= 8 * zoom) return null
        return cy * COLUMNS + cx
    }
}
