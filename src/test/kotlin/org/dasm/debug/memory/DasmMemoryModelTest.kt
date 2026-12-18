package org.dasm.debug.memory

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
        val set = ByteArray(DasmCharset.SIZE)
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
}
