// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

import beebslop.cpu.StateReader
import beebslop.cpu.StateWriter

/**
 * The paged ROMs at `&8000-&BFFF`, and the paged ROM select register (ROMSEL,
 * at `&FE30`), which picks one.
 *
 * On the Model A and B, the board has four sockets, which the *Advanced User
 * Guide* (chapter 21) numbers ROMs 12, 13, 14 and 15 (IC52, IC88, IC100 and
 * IC101), with 15 the highest priority. ROMSEL is write-only. Without a
 * sideways ROM expansion board, only its two low bits select a socket, so
 * every ROM appears under four ROM numbers: ROM 15 also answers as 3, 7 and 11
 * (MAME `bbcb.cpp`, `romsel_w`).
 *
 * With [fullDecoding], as on the B+ and Master, all four bits count: 16
 * banks, some of which can be sideways RAM ([installRam]). Bit 7 of ROMSEL
 * then pages in RAM below the ROM, which the bus handles; [romsel] keeps it.
 */
class PagedRoms(val fullDecoding: Boolean = false) {
    private val banks = arrayOfNulls<ByteArray>(BANKS)
    private val writable = BooleanArray(BANKS)

    /** The value last written to ROMSEL: the low 4 bits, and bit 7 with [fullDecoding]. */
    var romsel: Int = 0
        private set

    /** The bank selected, 0-15; on the A and B, 12-15. */
    val selectedBank: Int get() = if (fullDecoding) romsel and 0x0F else 12 + (romsel and 3)

    /** The board socket selected on the A and B, 0-3, where 3 is ROM 15. */
    val selectedSocket: Int get() = romsel and 3

    /** Fit a 16 KiB ROM as [romNumber]: 12-15 on the A and B, 0-15 otherwise. */
    fun install(romNumber: Int, image: ByteArray) {
        checkNumber(romNumber)
        require(image.size == ROM_SIZE) { "Paged ROM must be 16 KiB" }
        banks[romNumber] = image.copyOf()
        writable[romNumber] = false
    }

    /** Fit 16 KiB of sideways RAM as bank [number], cleared. */
    fun installRam(number: Int) {
        checkNumber(number)
        banks[number] = ByteArray(ROM_SIZE)
        writable[number] = true
    }

    fun remove(romNumber: Int) {
        checkNumber(romNumber)
        banks[romNumber] = null
        writable[romNumber] = false
    }

    /** The image in bank [number], or null if it is empty. Sideways RAM is live. */
    fun bank(number: Int): ByteArray? = banks[number]

    fun isRam(number: Int): Boolean = writable[number]

    private fun checkNumber(number: Int) {
        if (fullDecoding) require(number in 0..15) { "Banks are numbered 0-15" }
        else require(number in 12..15) { "The Model B board has sockets for ROMs 12-15" }
    }

    fun select(value: Int) {
        romsel = value and (if (fullDecoding) 0x8F else 0x0F)
    }

    /** ROMSEL and the sideways RAM; the ROMs are the host's. */
    internal fun save(out: StateWriter) {
        out.int(romsel)
        for (bank in 0 until BANKS) if (writable[bank]) out.bytes(banks[bank]!!)
    }

    internal fun restore(input: StateReader) {
        romsel = input.int(0..0xFF)
        for (bank in 0 until BANKS) if (writable[bank]) {
            val saved = input.bytes()
            require(saved.size == ROM_SIZE) { "The save state is damaged" }
            saved.copyInto(banks[bank]!!)
        }
    }

    /** An empty socket reads `&FF`, as in MAME. */
    fun read(address: Int): Int =
        banks[selectedBank]?.get(address and (ROM_SIZE - 1))?.toInt()?.and(0xFF) ?: EMPTY_SOCKET

    /** Writes reach the selected bank only if it is sideways RAM. */
    fun write(address: Int, value: Int) {
        val bank = selectedBank
        if (writable[bank]) banks[bank]!![address and (ROM_SIZE - 1)] = value.toByte()
    }

    companion object {
        const val BANKS = 16
        const val ROM_SIZE = 0x4000
        const val EMPTY_SOCKET = 0xFF
    }
}
