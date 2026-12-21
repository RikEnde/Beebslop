// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

import beebslop.cpu.StateReader
import beebslop.cpu.StateWriter

/**
 * The Master 128's MC146818 real-time clock, whose 50 bytes of battery-backed
 * RAM ([ram], "CMOS RAM") hold the `*CONFIGURE` settings.
 *
 * It sits on the system VIA: port A is its data bus, port B bit 7 its address
 * strobe (AS) and bit 6 its chip select; addressable latch bit 1 chooses
 * reading and bit 2 is the data strobe (DS). With the chip selected, the
 * address on port A is taken as AS falls; then, with AS low, reading puts the
 * register on port A, and writing stores port A as DS falls. This follows
 * MAME's `bbcm.cpp` and b2.
 *
 * Registers 0-9 are the time: seconds, alarm seconds, minutes, alarm minutes,
 * hours, alarm hours, day of the week (1 is Sunday), date, month and year.
 * They come from [time], the host's clock, in BCD or binary and 12- or 24-hour
 * as register B says; writing them is ignored, so the clock keeps the host's
 * time. Registers A-D are control and status: D reports the time and RAM
 * valid. 14-63 are the RAM. Alarms and the periodic interrupt aren't modelled.
 */
class Mc146818(cmos: ByteArray? = null) {
    /** The 50 bytes of RAM, registers 14-63; [DEFAULTS] if none are given. */
    val ram = ByteArray(RAM_SIZE).also { (cmos ?: DEFAULTS).let { from -> from.copyInto(it, 0, 0, minOf(from.size, RAM_SIZE)) } }

    /** The time now: seconds, minutes, hours, day of the week (1-7, Sunday 1), date, month, year (0-99). */
    var time: () -> IntArray = { intArrayOf(0, 0, 12, 1, 1, 1, 0) }

    /** Counts writes to [ram], so the host can tell when to save it. */
    var changes: Long = 0
        private set

    private var address = 0
    private val alarms = IntArray(3)
    private var registerA = 0x20
    private var registerB = 0x02

    fun read(register: Int = address): Int = when (val r = register and 0x3F) {
        0, 2, 4, 6, 7, 8, 9 -> timeRegister(r)
        1, 3, 5 -> alarms[r / 2]
        10 -> registerA
        11 -> registerB
        12 -> 0
        13 -> 0x80
        else -> ram[r - 14].toInt() and 0xFF
    }

    fun write(value: Int, register: Int = address) {
        val byte = value and 0xFF
        when (val r = register and 0x3F) {
            0, 2, 4, 6, 7, 8, 9 -> Unit
            1, 3, 5 -> alarms[r / 2] = byte
            10 -> registerA = byte and 0x7F
            11 -> registerB = byte
            12, 13 -> Unit
            else -> if (ram[r - 14] != byte.toByte()) {
                ram[r - 14] = byte.toByte()
                changes++
            }
        }
    }

    /** The RAM and registers; the time is the host's. */
    internal fun save(out: StateWriter) {
        out.bytes(ram)
        out.ints(alarms)
        out.int(address)
        out.int(registerA)
        out.int(registerB)
        out.boolean(oldAddressStrobe)
        out.boolean(oldDataStrobe)
    }

    /** Puts back what [save] wrote; a RAM that differs counts as a change, for the host to save. */
    internal fun restore(input: StateReader) {
        val saved = input.bytes()
        require(saved.size == RAM_SIZE) { "The save state is damaged" }
        if (!saved.contentEquals(ram)) {
            saved.copyInto(ram)
            changes++
        }
        val savedAlarms = input.ints()
        require(savedAlarms.size == alarms.size && savedAlarms.all { it in 0..0xFF }) { "The save state is damaged" }
        savedAlarms.copyInto(alarms)
        address = input.int(0..0x3F)
        registerA = input.int(0..0x7F)
        registerB = input.int(0..0xFF)
        oldAddressStrobe = input.boolean()
        oldDataStrobe = input.boolean()
    }

    // ------------------------------------------------- the system VIA wiring

    private var oldAddressStrobe = false
    private var oldDataStrobe = false

    /**
     * Apply the levels on the system VIA and latch: port A as driven, port B
     * as driven, and latch bits 1 (read) and 2 (DS). Returns what the clock
     * puts on port A, ANDed with [portA], or [portA] if it drives nothing.
     */
    fun bus(portA: Int, portB: Int, read: Boolean, dataStrobe: Boolean): Int {
        val selected = portB and 0x40 != 0
        val addressStrobe = portB and 0x80 != 0
        var result = portA
        if (selected) {
            if (oldAddressStrobe && !addressStrobe) address = portA and 0x3F
            if (!addressStrobe) {
                if (read) result = portA and read()
                else if (oldDataStrobe && !dataStrobe) write(portA)
            }
        }
        oldAddressStrobe = addressStrobe
        oldDataStrobe = dataStrobe
        return result
    }

    private fun timeRegister(r: Int): Int {
        val now = time()
        val binary = registerB and 0x04 != 0
        fun encode(value: Int) = if (binary) value else ((value / 10) shl 4) or (value % 10)
        return when (r) {
            0 -> encode(now[0])
            2 -> encode(now[1])
            4 -> if (registerB and 0x02 != 0) {
                encode(now[2])
            } else {
                val pm = now[2] >= 12
                val hour = (now[2] + 11) % 12 + 1
                encode(hour) or (if (pm) 0x80 else 0)
            }
            6 -> now[3]
            7 -> encode(now[4])
            8 -> encode(now[5])
            else -> encode(now[6] % 100)
        }
    }

    companion object {
        const val RAM_SIZE = 50

        /**
         * The settings a Master left the factory with, as MOS 3.20 stores them
         * after `*CONFIGURE LANG 12`, `FILE 9`, `MODE 7`, `TV 0,1`, `FLOPPY`,
         * `FDRIVE 0`, `DELAY 32`, `REPEAT 8`, `CAPS`, `LOUD`, `NOBOOT`,
         * `NOTUBE`, `NODIR`, `SCROLL`, `BAUD 7`, `DATA 4`, `PRINT 1` and
         * `IGNORE 10`, with every ROM inserted: BASIC and the DFS, in MODE 7.
         * Holding R at power-on clears the CMOS RAM instead, as on a real one.
         */
        val DEFAULTS: ByteArray
            get() = ByteArray(RAM_SIZE).also {
                intArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0xC9, 0xFF, 0xFF, 0x00, 0x00, 0x17, 0xE0, 0x20, 0x08, 0x0A, 0x38, 0x82)
                    .forEachIndexed { i, b -> it[i] = b.toByte() }
            }
    }
}
