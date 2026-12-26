package org.dasm.debug.memory

import com.intellij.util.xmlb.XmlSerializer
import junit.framework.TestCase

class DasmMemoryModelTest : TestCase() {
    private fun memory(vararg pokes: Pair<Int, Int>) = ByteArray(0x10000).also { m -> pokes.forEach { (a, v) -> m[a] = v.toByte() } }

    fun testChangedBytesSinceThePreviousStop() {
        val before = DasmMemorySnapshot("cpu", memory(0x0c00 to 1, 0x00d0 to 7))
        val after = DasmMemorySnapshot("cpu", memory(0x0c00 to 2, 0x00d0 to 7, 0xffff to 9))
        assertEquals(listOf(0x0c00, 0xffff), after.changedSince(before).stream().toArray().toList())
    }

    fun testNoChangesAgainstAnotherBankOrTheFirstStop() {
        val ram = DasmMemorySnapshot("ram", memory(0x0c00 to 1))
        val cpu = DasmMemorySnapshot("cpu", memory(0x0c00 to 2))
        assertTrue(cpu.changedSince(ram).isEmpty)
        assertTrue(cpu.changedSince(null).isEmpty)
    }

    fun testRowText() {
        assertEquals("\$0c10", DasmHexText.address(0xc1))
        assertEquals("0a", DasmHexText.byte(10))
        val bytes = "HELLO".toByteArray() + byteArrayOf(0, 0x7f, 0xa0.toByte())
        assertEquals("HELLO...", DasmHexText.text(bytes, 0))
        assertEquals("LO", DasmHexText.text(bytes, 3, 2))
    }

    /** `$ff13` bits 7-2 are address bits 15-10; `$ff07` bit 4 multicolor; `$ff12` bit 2 ROM. */
    fun testTedCharsetRegisters() {
        assertEquals(DasmCharset.TedCharset(0x2000, multicolor = false, inRom = false), DasmCharset.ted(0x08, 0x00, 0x21))
        assertEquals(DasmCharset.TedCharset(0xd000, multicolor = true, inRom = true), DasmCharset.ted(0x18, 0xc4, 0xd0))
        assertEquals(0xfc00, DasmCharset.ted(0, 0, 0xff).address)
    }

    fun testHiresPixels() {
        val row = 0b1000_0001
        assertEquals(0xffffff, DasmCharset.pixel(row, 0, false))
        assertEquals(0x000000, DasmCharset.pixel(row, 1, false))
        assertEquals(0xffffff, DasmCharset.pixel(row, 7, false))
    }

    /** Multicolor: bit pairs, each drawn two pixels wide. */
    fun testMulticolorPixels() {
        val row = 0b11_10_01_00
        assertEquals(listOf(0xffffff, 0xffffff, 0xb0b0b0, 0xb0b0b0, 0x606060, 0x606060, 0x000000, 0x000000), (0..7).map { DasmCharset.pixel(row, it, true) })
    }

    fun testRenderedGlyphs() {
        val set = ByteArray(DasmCharsetGrid().bytes)
        set[1 * 8 + 0] = 0x80.toByte()        // char 1: top-left pixel
        set[17 * 8 + 7] = 0x01                 // char 17 (row 1, column 1): bottom-right pixel
        val zoom = 2
        val image = DasmCharset.render(set, multicolor = false, zoom = zoom)
        val cell = 8 * zoom + 1
        assertEquals(16 * cell + 1, image.width)
        fun at(x: Int, y: Int) = image.getRGB(x, y) and 0xffffff
        assertEquals(0xffffff, at(1 + cell, 1))                                    // char 1, pixel (0,0)
        assertEquals(0x000000, at(1 + cell + zoom, 1))                             // char 1, pixel (1,0)
        assertEquals(0xffffff, at(1 + cell + 7 * zoom + 1, 1 + cell + 7 * zoom + 1)) // char 17, pixel (7,7)
        assertEquals(0x404040, at(0, 0))                                           // gap
    }

    fun testGlyphUnderTheMouse() {
        val zoom = 3
        val cell = 8 * zoom + 1
        assertEquals(0, DasmCharset.glyphAt(1, 1, zoom))
        assertEquals(17, DasmCharset.glyphAt(1 + cell + 5, 1 + cell + 5, zoom))
        assertEquals(255, DasmCharset.glyphAt(1 + 15 * cell, 1 + 15 * cell, zoom))
        assertNull(DasmCharset.glyphAt(0, 0, zoom))                     // gap
        assertNull(DasmCharset.glyphAt(16 * cell + 5, 1, zoom))          // outside
    }

    fun testGridOrder() {
        val rows = DasmCharsetGrid(32, 8, DasmCharsetOrder.ROWS)
        assertEquals(listOf(0, 1, 32, 255), listOf(rows.code(0, 0), rows.code(1, 0), rows.code(0, 1), rows.code(31, 7)))
        val columns = DasmCharsetGrid(32, 8, DasmCharsetOrder.COLUMNS)
        assertEquals(listOf(0, 8, 1, 255), listOf(columns.code(0, 0), columns.code(1, 0), columns.code(0, 1), columns.code(31, 7)))
        assertNull(rows.code(32, 0))
        assertNull(rows.code(0, 8))
    }

    /** Every cell once, whatever the shape; never more than 64 KB. */
    fun testGridSizes() {
        assertEquals(2048, DasmCharsetGrid().bytes)
        assertEquals(8000, DasmCharsetGrid(40, 25).bytes)
        assertEquals(0x10000, DasmCharsetGrid(256, 256).bytes)
        for (order in DasmCharsetOrder.entries) for ((c, r) in listOf(16 to 16, 16 to 4, 40 to 25, 1 to 256, 256 to 1, 256 to 256, 100 to 256)) {
            val grid = DasmCharsetGrid(c, r, order)
            val codes = (0 until grid.usedRows).flatMap { y -> (0 until grid.usedColumns).mapNotNull { x -> grid.code(x, y) } }
            assertEquals("$grid", (0 until grid.bytes / 8).toList(), codes.sorted())
            assertTrue("$grid", grid.usedColumns * grid.usedRows < DasmCharsetGrid.MAX_CELLS + 256)
        }
    }

    /** A 40 × 25 bitmap from an address that isn't aligned to anything. */
    fun testUnalignedBitmap() {
        val grid = DasmCharsetGrid(40, 25)
        val base = 0x2345
        assertEquals(base + 7999, grid.end(base))
        val bytes = ByteArray(grid.bytes)
        bytes[999 * 8 + 7] = 0x01                // the last pixel
        val image = DasmCharset.render(bytes, multicolor = false, zoom = 1, grid = grid)
        assertEquals(40 * 9 + 1 to 25 * 9 + 1, image.width to image.height)
        assertEquals(0xffffff, image.getRGB(39 * 9 + 8, 24 * 9 + 8) and 0xffffff)
        assertEquals(999, DasmCharset.glyphAt(39 * 9 + 8, 24 * 9 + 8, 1, grid))
        assertEquals("char \$41 (65) at \$254d", grid.describe(65, base))
        assertEquals("cell 300 (column 20, row 7) at \$2ca5", grid.describe(300, base))
        assertEquals("cell 300 (column 12, row 0) at \$2ca5", grid.copy(order = DasmCharsetOrder.COLUMNS).describe(300, base))
    }

    fun testWithoutGaps() {
        val grid = DasmCharsetGrid(40, 25)
        val image = DasmCharset.render(ByteArray(grid.bytes) { 0xff.toByte() }, multicolor = false, zoom = 2, grid = grid, gaps = false)
        assertEquals(640 to 400, image.width to image.height)
        assertTrue((0 until 400).all { y -> (0 until 640).all { x -> image.getRGB(x, y) and 0xffffff == 0xffffff } })
        assertEquals(0, DasmCharset.glyphAt(0, 0, 2, grid, gaps = false))
        assertEquals(41, DasmCharset.glyphAt(16, 16, 2, grid, gaps = false))
        assertEquals(999, DasmCharset.glyphAt(639, 399, 2, grid, gaps = false))
        assertNull(DasmCharset.glyphAt(640, 0, 2, grid, gaps = false))
    }

    fun testGridPastTheEndOfTheMemory() {
        val grid = DasmCharsetGrid(40, 25)
        val base = 0xfff3
        assertEquals(0xffff, grid.end(base))
        val image = DasmCharset.render(ByteArray(0x10000 - base), multicolor = false, zoom = 1, grid = grid) // 13 bytes
        assertEquals(0x000000, image.getRGB(1 + 9, 1) and 0xffffff)      // cell 1: 5 bytes left
        assertEquals(0x404040, image.getRGB(1 + 2 * 9, 1) and 0xffffff)  // cell 2: empty
        assertNotNull(grid.describe(1, base))
        assertNull(grid.describe(2, base))
    }

    fun testRenderedColumnsOrder() {
        val set = ByteArray(DasmCharsetGrid().bytes)
        set[9 * 8] = 0x80.toByte()             // char 9: column 1, row 1 of a 32x8 grid by columns
        val grid = DasmCharsetGrid(32, 8, DasmCharsetOrder.COLUMNS)
        val image = DasmCharset.render(set, multicolor = false, zoom = 1, grid = grid)
        assertEquals(32 * 9 + 1 to 8 * 9 + 1, image.width to image.height)
        assertEquals(0xffffff, image.getRGB(1 + 9, 1 + 9) and 0xffffff)
        assertEquals(9, DasmCharset.glyphAt(1 + 9, 1 + 9, 1, grid))
    }

    fun testSettingsSurviveSavingAndLoading() {
        val values = DasmMemorySettings.Values().apply {
            view = "Charset"
            hexAddress = "screen+40"
            hexBank = "ram"
            charsetFollowTed = false
            charsetAddress = "charset00"
            charsetMulticolor = true
            charsetZoom = 2
            charsetColumns = 32
            charsetRows = 8
            charsetGaps = false
            charsetOrder = DasmCharsetOrder.COLUMNS
        }
        val loaded = XmlSerializer.deserialize(XmlSerializer.serialize(values), DasmMemorySettings.Values::class.java)
        assertEquals(values, loaded)
        assertEquals("charset00", loaded.charsetAddress)
        assertEquals(DasmCharsetOrder.COLUMNS, loaded.charsetOrder)
        assertFalse(loaded.charsetFollowTed)
        assertFalse(loaded.charsetGaps)
    }
}
