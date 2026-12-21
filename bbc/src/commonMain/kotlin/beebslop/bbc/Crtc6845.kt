// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

import beebslop.cpu.StateReader
import beebslop.cpu.StateWriter

/** Receives the 6845's outputs, one call per character time. */
interface CrtcOutput {
    /**
     * One character time: memory address [ma], raster address [ra], display
     * enable [displayEnabled] and the cursor signal [cursor].
     */
    fun character(ma: Int, ra: Int, displayEnabled: Boolean, cursor: Boolean)

    /** Horizontal sync starts, before this character time's [character] call. */
    fun horizontalSync()

    /** Vertical sync starts or ends. */
    fun verticalSync(active: Boolean)
}

/**
 * The Hitachi HD6845S CRT controller, at `&FE00` (address) and `&FE01` (data),
 * repeated through `&FE07` (*Advanced User Guide*, chapter 18; MAME `bbcb.cpp`).
 * Each [tick] is one character, at 1 or 2 MHz as the video ULA selects. Counter
 * behavior follows MAME's `mc6845.cpp` (`hd6845s_device`).
 *
 * - A scan line is R0+1 characters. Horizontal sync starts at character R2.
 *   Characters 0 to R1-1 are displayed.
 * - A character row ends when the raster counter reaches R9. A frame is R4+1
 *   rows, then R5 extra scan lines. Rows 0 to R6-1 are displayed.
 * - The memory address starts each frame at R12/R13 and each row at the previous
 *   row's start plus R1.
 * - In interlace sync and video mode (R8 bits 0-1 both set), used by MODE 7, the
 *   raster counter steps by 2 and starts on the field number, and a row ends
 *   when it matches R9 ignoring bit 0. Each field of a 20-line teletext row is
 *   then 10 lines. In interlace modes the field alternates every frame. The
 *   extra half line of an interlaced field is not yet produced.
 * - Vertical sync starts at the start of row R7 and lasts R3 bits 4-7 scan
 *   lines, where 0 means 16.
 * - The cursor is shown at address R14/R15 on rasters R10 bits 0-4 to R11. R10
 *   bits 5-6 choose steady, off, or blinking every 16 or 32 fields.
 * - R8 bits 4-5 delay display enable by 0-2 characters, and bits 6-7 the
 *   cursor; 3 turns that output off (HD6845S datasheet). MOS uses no skew in
 *   modes 0-6. In MODE 7 it sets a display skew of 1 and a cursor skew of 2, to
 *   match the teletext path's delays (see [Video]).
 * - R12-R17 can be read back; the other registers read 0.
 */
class Crtc6845 : IoDevice {
    private val registers = IntArray(18)
    private var address = 0

    var character = 0; private set
    var raster = 0; private set
    var row = 0; private set
    private var inAdjust = false
    private var adjustLine = 0
    var field = 0; private set
    private var vsyncCounter = 0
    private var rowAddress = 0
    private var verticalDisplay = true
    private var cursorBlinkCount = 0
    private var cursorBlinkOn = true
    private var blinkHeld = false

    /** Display enable and cursor of recent characters, newest in bit 0, for skew. */
    private var displayHistory = 0
    private var cursorHistory = 0

    var vsync: Boolean = false
        private set

    /** Completed frames (fields, when interlaced). */
    var frames: Long = 0
        private set

    var output: CrtcOutput? = null

    fun register(index: Int): Int = registers[index]

    /** The display start address, R12 and R13. */
    val startAddress: Int get() = (registers[12] shl 8) or registers[13]

    /** The cursor address, R14 and R15. */
    val cursorAddress: Int get() = (registers[14] shl 8) or registers[15]

    /** The memory address of the current character. */
    val memoryAddress: Int get() = (rowAddress + character) and 0x3FFF

    override fun read(offset: Int): Int = peek(offset)

    override fun peek(offset: Int): Int =
        if (offset and 1 == 0) 0 else if (address in 12..17) registers[address] else 0

    override fun write(offset: Int, value: Int) {
        if (offset and 1 == 0) {
            address = value and 0x1F
        } else if (address < registers.size) {
            registers[address] = value and WRITE_MASKS[address]
        }
    }

    /** The registers and counters; [output] is the machine's. */
    internal fun save(out: StateWriter) {
        out.ints(registers)
        out.int(address)
        out.int(character)
        out.int(raster)
        out.int(row)
        out.boolean(inAdjust)
        out.int(adjustLine)
        out.int(field)
        out.int(vsyncCounter)
        out.int(rowAddress)
        out.boolean(verticalDisplay)
        out.int(cursorBlinkCount)
        out.boolean(cursorBlinkOn)
        out.int(displayHistory)
        out.int(cursorHistory)
        out.boolean(vsync)
        out.long(frames)
    }

    internal fun restore(input: StateReader) {
        val saved = input.ints()
        require(saved.size == registers.size && saved.indices.all { saved[it] and WRITE_MASKS[it].inv() == 0 }) { "The save state is damaged" }
        saved.copyInto(registers)
        address = input.int(0..0x1F)
        character = input.int(0..0xFF)
        raster = input.int(0..0x1F)
        row = input.int(0..0x7F)
        inAdjust = input.boolean()
        adjustLine = input.int(0..0xFF)
        field = input.int(0..1)
        vsyncCounter = input.int(0..0x0F)
        rowAddress = input.int(0..0x3FFF)
        verticalDisplay = input.boolean()
        cursorBlinkCount = input.int(0..0xFF)
        cursorBlinkOn = input.boolean()
        displayHistory = input.int(0..7)
        cursorHistory = input.int(0..7)
        vsync = input.boolean()
        frames = input.long()
    }

    private val interlaceVideo: Boolean get() = registers[8] and 0x03 == 0x03

    /** One character time. */
    fun tick() {
        output?.let { out ->
            if (character == registers[2]) out.horizontalSync()
            val displayEnabled = character < registers[1] && verticalDisplay && !inAdjust
            displayHistory = ((displayHistory shl 1) or (if (displayEnabled) 1 else 0)) and 0x07
            cursorHistory = ((cursorHistory shl 1) or (if (displayEnabled && cursorHere()) 1 else 0)) and 0x07
            out.character(memoryAddress, raster, skewed(displayHistory, 4), skewed(cursorHistory, 6))
        }
        if (character == registers[0]) {
            character = 0
            endScanLine()
        } else {
            character = (character + 1) and 0xFF
        }
    }

    /** The output delayed by the skew in R8 at [shift]; a skew of 3 keeps it off. */
    private fun skewed(history: Int, shift: Int): Boolean {
        val skew = (registers[8] shr shift) and 0x03
        return skew != 3 && (history shr skew) and 1 != 0
    }

    private fun cursorHere(): Boolean {
        if (memoryAddress != cursorAddress || !cursorBlinkOn) return false
        val start = registers[10] and 0x1F
        return raster in start..registers[11]
    }

    private fun endScanLine() {
        if (vsync) {
            vsyncCounter = (vsyncCounter + 1) and 0x0F
            if (vsyncCounter == (registers[3] shr 4)) setVsync(false)
        }
        if (inAdjust) {
            adjustLine++
            if (adjustLine >= registers[5]) startFrame()
            return
        }
        val rowEnds = if (interlaceVideo) raster shr 1 == registers[9] shr 1 else raster == registers[9]
        if (!rowEnds) {
            raster = (raster + if (interlaceVideo) 2 else 1) and 0x1F
            return
        }
        if (row == registers[4]) {
            if (registers[5] == 0) startFrame() else { inAdjust = true; adjustLine = 0 }
            return
        }
        row = (row + 1) and 0x7F
        rowAddress = (rowAddress + registers[1]) and 0x3FFF
        if (row == registers[6]) verticalDisplay = false
        raster = rowStartRaster()
        checkVsyncStart()
    }

    private fun startFrame() {
        frames++
        field = if (registers[8] and 0x01 != 0) field xor 1 else 0
        inAdjust = false
        row = 0
        rowAddress = startAddress
        verticalDisplay = registers[6] != 0
        raster = rowStartRaster()
        updateCursorBlink()
        checkVsyncStart()
    }

    private fun updateCursorBlink() {
        if (blinkHeld) return
        val before = cursorBlinkCount
        cursorBlinkCount = (cursorBlinkCount + 1) and 0xFF
        cursorBlinkOn = when (registers[10] and 0x60) {
            0x00 -> true
            0x20 -> false
            0x40 -> if ((before xor cursorBlinkCount) and 0x10 != 0) !cursorBlinkOn else cursorBlinkOn
            else -> if ((before xor cursorBlinkCount) and 0x20 != 0) !cursorBlinkOn else cursorBlinkOn
        }
    }

    /** A 6845 with these registers, at the start of a frame, whose cursor stays as it is now: see [Video.drawScreenInto]. */
    internal fun atFrameStart(): Crtc6845 {
        val copy = Crtc6845()
        registers.copyInto(copy.registers)
        copy.cursorBlinkOn = cursorBlinkOn
        copy.blinkHeld = true
        copy.startFrame()
        return copy
    }

    private fun rowStartRaster() = if (interlaceVideo) field else 0

    private fun checkVsyncStart() {
        if (!vsync && row == registers[7]) {
            vsyncCounter = 0
            setVsync(true)
        }
    }

    private fun setVsync(level: Boolean) {
        vsync = level
        output?.verticalSync(level)
    }

    companion object {
        /** Bits implemented in R0-R17. */
        private val WRITE_MASKS = intArrayOf(
            0xFF, 0xFF, 0xFF, 0xFF, 0x7F, 0x1F, 0x7F, 0x7F, 0xF3,
            0x1F, 0x7F, 0x1F, 0x3F, 0xFF, 0x3F, 0xFF, 0x3F, 0xFF,
        )
    }
}
