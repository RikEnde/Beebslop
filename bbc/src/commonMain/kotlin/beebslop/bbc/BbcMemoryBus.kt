// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

import beebslop.cpu.MemoryBus
import beebslop.cpu.StateReader
import beebslop.cpu.StateWriter

/**
 * Address decoding (*Advanced User Guide*, chapter 17, for the Model B):
 *
 * | Address | Contents |
 * |---|---|
 * | `&0000-&7FFF` | RAM, 32 KiB; on the Model A, 16 KiB, repeated at `&4000` |
 * | `&8000-&BFFF` | Paged ROM, selected by ROMSEL |
 * | `&C000-&FBFF` | MOS ROM |
 * | `&FC00-&FCFF` | FRED, 1 MHz bus |
 * | `&FD00-&FDFF` | JIM, 1 MHz bus |
 * | `&FE00-&FEFF` | SHEILA, the I/O devices |
 * | `&FF00-&FFFF` | MOS ROM |
 *
 * The B+ and Master add RAM, paged by ROMSEL bit 7 and the access control
 * register ACCCON at `&FE34`:
 *
 * - Shadow RAM, 20 KiB at `&3000-&7FFF`, which the display can show instead
 *   of main RAM ([displayShadow]). On the B+, ACCCON bit 7 shows it, and the
 *   CPU reaches it only from code in the MOS's VDU driver at `&C000-&DFFF`
 *   (or at `&A000-&AFFF` with the paged RAM in). On the Master, ACCCON bit 0
 *   (D) shows it; bit 2 (X) gives it to all code, and bit 1 (E) to the VDU
 *   driver, unless HAZEL is paged in.
 * - Paged RAM below the ROM when ROMSEL bit 7 is set: 12 KiB at `&8000-&AFFF`
 *   on the B+, 4 KiB ("ANDY") at `&8000-&8FFF` on the Master.
 * - On the Master, HAZEL, 8 KiB at `&C000-&DFFF` in place of the MOS when
 *   ACCCON bit 3 (Y) is set. Bit 6 (TST) puts the MOS ROM at `&FC00-&FEFF` for
 *   reads, and bit 7 (IRR) asserts IRQ.
 *
 * The CPU tells the bus where each instruction starts
 * ([MemoryBus.instructionStart]), which decides whether it is VDU driver code.
 * This follows MAME's `bbcbp.cpp` and `bbcm.cpp` and Tom Seddon's notes in b2.
 *
 * Each bus call advances [clock] by one bus cycle, stretched for 1 MHz devices,
 * and then performs the access. Reads from absent hardware follow MAME: `&FE`
 * in SHEILA, but `&FF` with no disc controller fitted, and `&FF` from FRED and
 * JIM with nothing on the 1 MHz bus. Real hardware leaves the data bus floating
 * there; other emulators differ (b2 returns 0).
 */
class BbcMemoryBus(
    val ram: ByteArray,
    osRom: ByteArray,
    val roms: PagedRoms,
    val clock: BbcClock,
    val model: BbcModel = BbcModel.B,
) : MemoryBus {
    private val os = osRom.copyOf()
    private val ramMask = model.ramSize - 1

    /** Shadow RAM, indexed by address: only `&3000-&7FFF` is used. Null without it. */
    val shadow: ByteArray? = if (model.hasShadowRam) ByteArray(0x8000) else null

    /** RAM paged in at `&8000` by ROMSEL bit 7: 12 KiB on the B+, 4 KiB on the Master. */
    val pagedRam: ByteArray? = when {
        model.isBPlus -> ByteArray(0x3000)
        model.isMaster -> ByteArray(0x1000)
        else -> null
    }

    /** The Master's HAZEL: 8 KiB at `&C000-&DFFF`. */
    val hazel: ByteArray? = if (model.isMaster) ByteArray(0x2000) else null

    /** The access control register at `&FE34` (B+ and Master). */
    var acccon: Int = 0
        private set

    /** Called when the display switches between main and shadow RAM. */
    var onDisplayChange: ((shadow: Boolean) -> Unit)? = null

    /** The display shows shadow RAM. */
    val displayShadow: Boolean
        get() = when {
            model.isBPlus -> acccon and 0x80 != 0
            model.isMaster -> acccon and 0x01 != 0
            else -> false
        }

    /** ACCCON's IRR bit: the Master asserts IRQ while it is set. */
    val interruptRequested: Boolean get() = model.isMaster && acccon and 0x80 != 0

    /** Where the instruction running now started. */
    private var instructionAddress = 0

    private val devices = arrayOfNulls<IoDevice>(256)
    private val deviceStart = IntArray(256)
    private val oneMhz = BooleanArray(256)
    private val empty = IntArray(256) { UNMAPPED_SHEILA }

    init {
        require(ram.size == 0x8000) { "RAM must be 32 KiB" }
        require(os.size == 0x4000) { "MOS ROM must be 16 KiB" }
        if (model.isMaster) {
            // The Master's 1 MHz devices: CRTC to ADC, and the VIAs.
            for (offset in 0x00..0x1F) oneMhz[offset] = true
            for (offset in 0x40..0x7F) oneMhz[offset] = true
        } else {
            for (region in SheilaRegion.entries) for (offset in region.first..region.last) oneMhz[offset] = region.oneMhz
            for (offset in SheilaRegion.FDC.first..SheilaRegion.FDC.last) empty[offset] = EMPTY_DISC_SLOT
        }
    }

    /** Connect a device to its SHEILA region (Model A, B and B+); ROMSEL is part of the bus. */
    fun attach(region: SheilaRegion, device: IoDevice?) {
        require(region != SheilaRegion.ROMSEL) { "ROMSEL is built into the bus" }
        attach(region.first, region.last, device)
    }

    /**
     * Connect [device] to SHEILA offsets [first] to [last]; it is given offsets
     * from [first], and decides itself how its registers repeat.
     */
    fun attach(first: Int, last: Int, device: IoDevice?) {
        for (offset in first..last) {
            devices[offset] = device
            deviceStart[offset] = first
        }
    }

    override fun instructionStart(address: Int) {
        instructionAddress = address
    }

    override fun read(address: Int): Int {
        val location = address and 0xFFFF
        advanceForAccess(location)
        return readMapped(location, sideEffects = true)
    }

    override fun write(address: Int, value: Int) {
        val location = address and 0xFFFF
        advanceForAccess(location)
        val byte = value.toByte()
        when (location shr 12) {
            0x0, 0x1, 0x2 -> ram[location and ramMask] = byte
            0x3, 0x4, 0x5, 0x6, 0x7 -> if (shadowAccess()) shadow!![location] = byte else ram[location and ramMask] = byte
            0x8, 0x9, 0xA, 0xB -> {
                val paged = pagedRamOffset(location)
                if (paged >= 0) pagedRam!![paged] = byte else roms.write(location, value)
            }
            0xC, 0xD -> if (hazelPaged()) hazel!![location - 0xC000] = byte
            0xF -> if (location in 0xFE00..0xFEFF) writeSheila(location and 0xFF, value and 0xFF)
            // ROM, FRED and JIM with nothing fitted ignore writes.
        }
    }

    /** Debugger read without changing time or device state. */
    fun peek(address: Int): Int = readMapped(address and 0xFFFF, sideEffects = false)

    /** What the display reads: main RAM, or shadow RAM when [displayShadow]. */
    val screenMemory: ByteArray get() = if (displayShadow) shadow!! else ram

    /** ACCCON, ROMSEL and the RAM beyond main RAM: shadow, paged, HAZEL and sideways. */
    internal fun save(out: StateWriter) {
        out.int(acccon)
        out.int(instructionAddress)
        for (memory in listOfNotNull(shadow, pagedRam, hazel)) out.bytes(memory)
        roms.save(out)
    }

    /** Puts back what [save] wrote; the display then shows the RAM it did. */
    internal fun restore(input: StateReader) {
        acccon = input.int(0..0xFF)
        instructionAddress = input.int(0..0xFFFF)
        for (memory in listOfNotNull(shadow, pagedRam, hazel)) {
            val saved = input.bytes()
            require(saved.size == memory.size) { "The save state is damaged" }
            saved.copyInto(memory)
        }
        roms.restore(input)
        onDisplayChange?.invoke(displayShadow)
    }

    private fun readMapped(address: Int, sideEffects: Boolean): Int = when (address shr 12) {
        0x0, 0x1, 0x2 -> ram[address and ramMask].toInt() and 0xFF
        0x3, 0x4, 0x5, 0x6, 0x7 ->
            (if (shadowAccess()) shadow!![address] else ram[address and ramMask]).toInt() and 0xFF
        0x8, 0x9, 0xA, 0xB -> {
            val paged = pagedRamOffset(address)
            if (paged >= 0) pagedRam!![paged].toInt() and 0xFF else roms.read(address)
        }
        0xC, 0xD -> (if (hazelPaged()) hazel!![address - 0xC000] else os[address and 0x3FFF]).toInt() and 0xFF
        0xF -> when {
            address < 0xFC00 || address >= 0xFF00 -> os[address and 0x3FFF].toInt() and 0xFF
            model.isMaster && acccon and TST != 0 -> os[address and 0x3FFF].toInt() and 0xFF
            address < 0xFE00 -> EMPTY_ONE_MHZ_BUS
            else -> readSheila(address and 0xFF, sideEffects)
        }
        else -> os[address and 0x3FFF].toInt() and 0xFF
    }

    /** The CPU reaches shadow RAM at `&3000-&7FFF` now. */
    private fun shadowAccess(): Boolean {
        if (shadow == null) return false
        val pc = instructionAddress
        return if (model.isBPlus) {
            if (acccon and 0x80 == 0) return false
            pc in 0xC000..0xDFFF || (roms.romsel and 0x80 != 0 && pc in 0xA000..0xAFFF)
        } else {
            if (acccon and HAZEL == 0 && pc in 0xC000..0xDFFF) acccon and 0x02 != 0 else acccon and 0x04 != 0
        }
    }

    /** The offset in [pagedRam] for [address], or -1 if the paged ROM is there. */
    private fun pagedRamOffset(address: Int): Int {
        val paged = pagedRam ?: return -1
        if (roms.romsel and 0x80 == 0) return -1
        val offset = address - 0x8000
        return if (offset < paged.size) offset else -1
    }

    private fun hazelPaged(): Boolean = hazel != null && acccon and HAZEL != 0

    private fun readSheila(offset: Int, sideEffects: Boolean): Int {
        when {
            offset in 0x30..0x3F && !model.fullRomDecoding -> return UNMAPPED_SHEILA
            offset in 0x30..0x33 -> return if (model.isMaster) roms.romsel else UNMAPPED_SHEILA
            offset in 0x34..0x37 && model.hasShadowRam -> return if (model.isMaster) acccon else UNMAPPED_SHEILA
        }
        val device = devices[offset] ?: return empty[offset]
        val relative = offset - deviceStart[offset]
        return if (sideEffects) device.read(relative) else device.peek(relative)
    }

    private fun writeSheila(offset: Int, value: Int) {
        if (offset in 0x30..0x3F && !model.fullRomDecoding || offset in 0x30..0x33) {
            roms.select(value)
            return
        }
        if (offset in 0x34..0x37 && model.hasShadowRam) {
            val wasShadow = displayShadow
            acccon = if (model.isBPlus) value and 0x80 else value
            if (displayShadow != wasShadow) onDisplayChange?.invoke(displayShadow)
            return
        }
        devices[offset]?.write(offset - deviceStart[offset], value)
    }

    private fun advanceForAccess(address: Int) {
        val stretched = when {
            address < 0xFC00 || address >= 0xFF00 -> false
            address < 0xFE00 -> true
            else -> oneMhz[address and 0xFF]
        }
        if (stretched) clock.stretchedCycle() else clock.cycle()
    }

    companion object {
        const val UNMAPPED_SHEILA = 0xFE
        const val EMPTY_ONE_MHZ_BUS = 0xFF
        const val EMPTY_DISC_SLOT = 0xFF

        /** Master ACCCON bits. */
        private const val HAZEL = 0x08
        private const val TST = 0x40
    }
}
