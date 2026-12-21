// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

import beebslop.cpu.StateReader
import beebslop.cpu.StateWriter

/**
 * The WD1770 floppy disc controller of the B+ and Master, with two drives,
 * and the drive control latch beside it.
 *
 * - On the B+ ([Board.B_PLUS]) the board is at `&FE80-&FE9F`: the control
 *   latch at offsets 0-3, the 1770's status/command, track, sector and data
 *   registers at 4-7, repeating every 8 bytes. Latch bits: 0 and 1 select drive
 *   0 or 1, 2 the side, 3 single density, 5 low holds the 1770 in reset.
 * - On the Master ([Board.MASTER]) the latch is at `&FE24` and the registers at
 *   `&FE28-&FE2B`, repeated at `&FE2C`. Latch bits: 0 and 1 the drive, 2 low
 *   reset, 4 the side, 5 single density.
 *
 * The 1770's INTRQ and DRQ both drive NMI: Acorn's DFS moves each byte in its
 * NMI handler. The latch reads back what was written, except that with no
 * drive selected it reads as drive 0: DFS 2.26 finds the 1770 by reading it
 * and checking that bit 0 or 1 is set, as b2's notes record.
 *
 * Discs are modelled sector by sector ([Disc]), at single density only, which
 * is what DFS uses: a command at double density finds no sectors. The disc
 * turns at 300 rpm and a byte passes every 64 µs; sectors are found where they
 * lie on the track. Steps take 6, 12, 20 or 30 ms as the command's rate bits
 * say; commands that start the motor wait six turns for it unless told not
 * to, and it stops after ten idle turns. A missing sector is reported after
 * five turns. A drive without a disc gives no index pulses, so a command on it
 * waits until it is abandoned, as on a real drive. A byte the CPU doesn't take
 * or give in time is lost: reading carries on, writing stops.
 *
 * Write Track takes the track from the CPU as DFS builds it: after the `&00`
 * sync bytes, `&FE` starts an ID field and `&F8`-`&FB` a data field; `&F7`
 * writes the two CRC bytes. The sectors it finds replace the track's.
 *
 * Commands and status bits are from the WD177x datasheet; MAME's `wd_fdc.cpp`
 * and its B+ and Master drivers, and b2's notes on the latches, were consulted
 * for the order of events and the wiring. Adapted from Arcslop's WD1772.
 */
class Wd1770(private val board: Board) : DiscController {
    enum class Board { B_PLUS, MASTER }

    override val drives = arrayOf(DiscDrive(), DiscDrive())

    /** The drive control latch, as last written. */
    var control = 0
        private set
    private var selected = -1
    private var side = 0
    private var doubleDensity = false

    private var trackRegister = 0
    private var sectorRegister = 0
    private var dataRegister = 0
    private var command = 0
    private var direction = 1

    private var busy = false
    private var typeOne = true
    private var flags = 0
    private var dataRequest = false
    private var intrq = false

    override var motorOn = false
        private set
    private var spunUp = false
    private var idleTurns = 0
    private var indexesToWait = -1
    private var afterIndexes: (() -> Unit)? = null

    /** Ticks since the index hole; both drives turn in step. */
    private var revolution = 0
    private var wait = 0
    private var action: (() -> Unit)? = null

    // A transfer under way.
    private var sector: Disc.Sector? = null
    private var bytes = ByteArray(0)
    private var position = 0
    private val formatted = ArrayList<Byte>()

    private val disc: Disc? get() = if (selected >= 0) drives[selected].disc else null

    override val interrupt: Boolean get() = intrq || dataRequest

    private val controlReadBack: Int get() = if (control and 3 == 0) control or 1 else control

    override fun read(offset: Int): Int {
        if (isControl(offset)) return controlReadBack
        return when (offset and 3) {
            0 -> {
                intrq = false
                status()
            }
            1 -> trackRegister
            2 -> sectorRegister
            else -> {
                dataRequest = false
                dataRegister
            }
        }
    }

    override fun peek(offset: Int): Int {
        if (isControl(offset)) return controlReadBack
        return when (offset and 3) {
            0 -> status()
            1 -> trackRegister
            2 -> sectorRegister
            else -> dataRegister
        }
    }

    override fun write(offset: Int, value: Int) {
        val byte = value and 0xFF
        if (isControl(offset)) {
            writeControl(byte)
            return
        }
        when (offset and 3) {
            0 -> command(byte)
            1 -> if (!busy) trackRegister = byte
            2 -> if (!busy) sectorRegister = byte
            else -> {
                dataRegister = byte
                dataRequest = false
            }
        }
    }

    private fun isControl(offset: Int): Boolean = when (board) {
        Board.B_PLUS -> offset and 4 == 0
        Board.MASTER -> offset < 4
    }

    private fun writeControl(value: Int) {
        if (decodeControl(value)) resetChip()
    }

    /** Takes the latch's drive, side and density from [value]; returns true if it holds the 1770 in reset. */
    private fun decodeControl(value: Int): Boolean {
        control = value
        selected = when {
            value and 1 != 0 -> 0
            value and 2 != 0 -> 1
            else -> -1
        }
        val reset: Boolean
        when (board) {
            Board.B_PLUS -> {
                side = (value shr 2) and 1
                doubleDensity = value and 0x08 == 0
                reset = value and 0x20 == 0
            }
            Board.MASTER -> {
                side = (value shr 4) and 1
                doubleDensity = value and 0x20 == 0
                reset = value and 0x04 == 0
            }
        }
        return reset
    }

    /** A command is under way; [save] can't keep one, so it is best to wait for it to end. */
    override val commandRunning: Boolean get() = busy

    /**
     * The registers, the latch, the motor and the heads; the discs are media,
     * saved apart ([Disc.saveState]). A command under way can't be kept: it is
     * saved as though abandoned, ending with Record Not Found, so DFS retries it.
     */
    internal fun save(out: StateWriter) {
        out.int(control)
        out.int(trackRegister)
        out.int(sectorRegister)
        out.int(dataRegister)
        out.int(command)
        out.int(direction)
        out.int(if (busy) flags or RECORD_NOT_FOUND else flags)
        out.boolean(typeOne)
        out.boolean(dataRequest && !busy)
        out.boolean(intrq || busy)
        out.boolean(motorOn)
        out.boolean(spunUp)
        out.int(idleTurns)
        out.int(revolution)
        for (drive in drives) out.int(drive.headTrack)
    }

    internal fun restore(input: StateReader) {
        resetChip()
        decodeControl(input.int(0..0xFF))
        trackRegister = input.int(0..0xFF)
        sectorRegister = input.int(0..0xFF)
        dataRegister = input.int(0..0xFF)
        command = input.int(0..0xFF)
        direction = input.int(-1..1)
        flags = input.int(0..0xFF)
        typeOne = input.boolean()
        dataRequest = input.boolean()
        intrq = input.boolean()
        motorOn = input.boolean()
        spunUp = input.boolean()
        idleTurns = input.int(0..Int.MAX_VALUE)
        revolution = input.int(0 until REVOLUTION)
        for (drive in drives) drive.headTrack = input.int(0..MAX_HEAD_TRACK)
    }

    /** The machine's reset clears the latch, which holds the 1770 in reset. */
    override fun reset() {
        writeControl(0)
    }

    private fun resetChip() {
        busy = false
        typeOne = true
        flags = 0
        action = null
        wait = 0
        afterIndexes = null
        indexesToWait = -1
        trackRegister = 0
        sectorRegister = 1
        dataRequest = false
        intrq = false
        motorOn = false
        spunUp = false
    }

    private fun status(): Int {
        var value = flags
        if (motorOn) value = value or 0x80
        if (busy) value = value or 0x01
        if (typeOne) {
            if (disc?.writeProtected == true) value = value or 0x40
            if (spunUp) value = value or 0x20
            if (selected >= 0 && drives[selected].headTrack == 0) value = value or 0x04
            if (indexPulse()) value = value or 0x02
        } else if (dataRequest) {
            value = value or 0x02
        }
        return value
    }

    private fun indexPulse(): Boolean = disc != null && motorOn && revolution < INDEX_PULSE

    // ---------------------------------------------------------------- commands

    private fun command(value: Int) {
        if (value and 0xF0 == 0xD0) {
            forceInterrupt(value)
            return
        }
        if (busy) return
        command = value
        intrq = false
        dataRequest = false
        busy = true
        flags = 0
        typeOne = value < 0x80
        idleTurns = 0
        val spinUp = !motorOn && value and 0x08 == 0
        motorOn = true
        if (spinUp) {
            spunUp = false
            afterTurns(6) {
                spunUp = true
                begin()
            }
        } else {
            after(BYTE_TICKS) { begin() }
        }
    }

    private fun begin() {
        when (command ushr 4) {
            0x0 -> stepTo(0, restore = true)
            0x1 -> stepTo(dataRegister, restore = false)
            0x2, 0x3 -> step(direction)
            0x4, 0x5 -> step(1)
            0x6, 0x7 -> step(-1)
            0x8, 0x9 -> settleThen { findSector { readSector() } }
            0xA, 0xB -> if (disc?.writeProtected == true) {
                flags = flags or WRITE_PROTECT
                finish()
            } else {
                settleThen { findSector { writeSector() } }
            }
            0xC -> settleThen { readAddress() }
            0xE -> settleThen { finish() } // Read Track: not modelled
            else -> if (disc?.writeProtected == true) {
                flags = flags or WRITE_PROTECT
                finish()
            } else {
                settleThen { writeTrack() }
            }
        }
    }

    private fun stepTicks(): Int = STEP_MS[command and 3] * TICKS_PER_MS

    private fun stepTo(target: Int, restore: Boolean) {
        val drive = selected
        val from = if (restore) 255 else trackRegister
        val steps = if (restore) (if (drive >= 0) drives[drive].headTrack else 0) else kotlin.math.abs(target - from)
        if (target != from) direction = if (target > from) 1 else -1
        if (drive >= 0) {
            val head = drives[drive]
            head.headTrack = if (restore) 0 else (head.headTrack + (target - from)).coerceIn(0, MAX_HEAD_TRACK)
        }
        trackRegister = target
        after(steps * stepTicks() + 1) { verifyThen() }
    }

    private fun step(towards: Int) {
        direction = towards
        val drive = selected
        if (drive >= 0) drives[drive].headTrack = (drives[drive].headTrack + towards).coerceIn(0, MAX_HEAD_TRACK)
        if (command and 0x10 != 0) trackRegister = (trackRegister + towards) and 0xFF
        after(stepTicks()) { verifyThen() }
    }

    /** With the verify bit, check an ID field on this track carries the track register's number. */
    private fun verifyThen() {
        if (command and 0x04 == 0) {
            finish()
            return
        }
        after(SETTLE) {
            val match = currentTrack().firstOrNull { it.track == trackRegister }
            if (match == null) {
                afterTurns(5) {
                    flags = flags or RECORD_NOT_FOUND
                    finish()
                }
            } else {
                after(untilIdEnd(match)) { finish() }
            }
        }
    }

    private fun settleThen(next: () -> Unit) {
        if (command and 0x04 != 0) after(SETTLE) { next() } else next()
    }

    /** The sectors under the head; none at double density, or with no disc. */
    private fun currentTrack(): List<Disc.Sector> {
        val drive = selected
        if (drive < 0 || doubleDensity) return emptyList()
        return drives[drive].disc?.track(side, drives[drive].headTrack)?.sectors ?: emptyList()
    }

    /** Ticks until [target]'s ID field and its CRC have next passed the head. */
    private fun untilIdEnd(target: Disc.Sector): Int {
        val at = ((target.position + ID_BYTES) * BYTE_TICKS) % REVOLUTION
        return ((at - revolution) % REVOLUTION + REVOLUTION) % REVOLUTION + 1
    }

    private fun findSector(then: () -> Unit) {
        val found = currentTrack().firstOrNull { it.track == trackRegister && it.number == sectorRegister }
        if (found == null) {
            afterTurns(5) {
                flags = flags or RECORD_NOT_FOUND
                finish()
            }
            return
        }
        sector = found
        after(untilIdEnd(found)) { then() }
    }

    private fun readSector() {
        bytes = sector!!.data
        position = 0
        after(ID_TO_DATA) { readByte() }
    }

    private fun readByte() {
        if (position < bytes.size) {
            if (dataRequest) flags = flags or LOST_DATA
            dataRegister = bytes[position++].toInt() and 0xFF
            dataRequest = true
            after(BYTE_TICKS) { readByte() }
            return
        }
        // The CRC, then on to the next sector for a multiple-sector read.
        after(2 * BYTE_TICKS) {
            if (command and 0x10 != 0) {
                sectorRegister = (sectorRegister + 1) and 0xFF
                findSector { readSector() }
            } else {
                finish()
            }
        }
    }

    private fun writeSector() {
        val target = sector!!
        position = 0
        dataRequest = true
        // The first byte must come within the gap before the data field.
        after(ID_TO_DATA) {
            if (dataRequest) {
                flags = flags or LOST_DATA
                finish()
                return@after
            }
            writeByte(target)
        }
    }

    private fun writeByte(target: Disc.Sector) {
        if (position > 0 && dataRequest) {
            flags = flags or LOST_DATA
            dataRegister = 0
        }
        target.data[position++] = dataRegister.toByte()
        if (position < target.data.size) {
            dataRequest = true
            after(BYTE_TICKS) { writeByte(target) }
        } else {
            disc?.changed()
            after(2 * BYTE_TICKS) {
                if (command and 0x10 != 0) {
                    sectorRegister = (sectorRegister + 1) and 0xFF
                    findSector { writeSector() }
                } else {
                    finish()
                }
            }
        }
    }

    private fun readAddress() {
        val track = currentTrack()
        if (track.isEmpty()) {
            afterTurns(5) {
                flags = flags or RECORD_NOT_FOUND
                finish()
            }
            return
        }
        // The next ID field round.
        val next = track.minBy { untilIdEnd(it) }
        after(untilIdEnd(next)) {
            bytes = byteArrayOf(next.track.toByte(), next.head.toByte(), next.number.toByte(), next.sizeCode.toByte(), 0, 0)
            position = 0
            sectorRegister = next.track
            readIdByte()
        }
    }

    private fun readIdByte() {
        if (position < bytes.size) {
            if (dataRequest) flags = flags or LOST_DATA
            dataRegister = bytes[position++].toInt() and 0xFF
            dataRequest = true
            after(BYTE_TICKS) { readIdByte() }
        } else {
            finish()
        }
    }

    private fun writeTrack() {
        formatted.clear()
        dataRequest = true
        // Writing starts at the index hole and runs for one turn.
        afterTurns(1) {
            if (dataRequest) {
                flags = flags or LOST_DATA
                finish()
                return@afterTurns
            }
            position = 0
            formatByte()
        }
    }

    private fun formatByte() {
        if (position > 0 && dataRequest) flags = flags or LOST_DATA
        val value = if (dataRequest && position > 0) 0xFF else dataRegister
        if (value == 0xF7) {
            // Two CRC bytes.
            formatted.add(0)
            formatted.add(0)
            position += 2
        } else {
            formatted.add(value.toByte())
            position++
        }
        if (position < Disc.BYTES_PER_TRACK) {
            dataRequest = true
            after(BYTE_TICKS) { formatByte() }
        } else {
            dataRequest = false
            val drive = selected
            if (drive >= 0 && !doubleDensity && side < (disc?.sides ?: 0)) {
                disc?.format(side, drives[drive].headTrack, parseTrack(formatted))
            }
            finish()
        }
    }

    /** The sectors in a track as Write Track was given it, at single density. */
    private fun parseTrack(stream: List<Byte>): List<Disc.Sector> {
        val sectors = mutableListOf<Disc.Sector>()
        var i = 0
        var id: IntArray? = null
        var idPosition = 0
        while (i < stream.size) {
            val b = stream[i].toInt() and 0xFF
            val afterSync = i > 0 && stream[i - 1].toInt() == 0
            if (afterSync && b == 0xFE && i + 4 < stream.size) {
                id = IntArray(4) { stream[i + 1 + it].toInt() and 0xFF }
                idPosition = i + 1
                i += 5
                continue
            }
            if (afterSync && b in 0xF8..0xFB && id != null) {
                val size = 128 shl (id[3] and 3)
                val data = ByteArray(size) { stream.getOrElse(i + 1 + it) { 0 } }
                sectors += Disc.Sector(id[0], id[1], id[2], id[3] and 3, idPosition, data)
                id = null
                i += size + 1
                continue
            }
            i++
        }
        return sectors
    }

    private fun forceInterrupt(value: Int) {
        if (busy) {
            busy = false
            action = null
            wait = 0
            afterIndexes = null
            indexesToWait = -1
            dataRequest = false
        } else {
            typeOne = true
            flags = 0
        }
        if (value and 0x08 != 0) intrq = true
        idleTurns = 0
    }

    private fun finish() {
        busy = false
        dataRequest = false
        intrq = true
        idleTurns = 0
    }

    // ---------------------------------------------------------------- time

    private fun after(ticks: Int, next: () -> Unit) {
        action = next
        wait = maxOf(1, ticks)
    }

    /** Run [next] once [turns] index pulses have passed; with no disc there are none. */
    private fun afterTurns(turns: Int, next: () -> Unit) {
        action = null
        wait = 0
        afterIndexes = next
        indexesToWait = turns
    }

    override fun tick() {
        if (++revolution >= REVOLUTION) {
            revolution = 0
            index()
        }
        if (wait > 0 && --wait == 0) {
            val next = action
            action = null
            next?.invoke()
        }
    }

    private fun index() {
        if (!motorOn) return
        if (disc != null && indexesToWait > 0 && --indexesToWait == 0) {
            val next = afterIndexes
            afterIndexes = null
            indexesToWait = -1
            next?.invoke()
        }
        if (!busy && ++idleTurns >= MOTOR_OFF_TURNS) {
            motorOn = false
            spunUp = false
        }
    }

    companion object {
        private const val TICKS_PER_MS = BbcClock.TICKS_PER_SECOND / 1000

        /** A byte at single density: 64 µs. */
        const val BYTE_TICKS = 128

        /** One turn at 300 rpm. */
        const val REVOLUTION = Disc.BYTES_PER_TRACK * BYTE_TICKS
        private const val INDEX_PULSE = 4 * TICKS_PER_MS

        /** A sector's position is its first ID byte: four ID bytes and the CRC follow. */
        private const val ID_BYTES = 6
        /** From the end of the ID field to the first data byte. */
        private const val ID_TO_DATA = (Disc.DATA_OFFSET - ID_BYTES) * BYTE_TICKS
        private val STEP_MS = intArrayOf(6, 12, 20, 30)
        private const val SETTLE = 30 * TICKS_PER_MS
        private const val MOTOR_OFF_TURNS = 10
        private const val MAX_HEAD_TRACK = 83

        private const val WRITE_PROTECT = 0x40
        private const val RECORD_NOT_FOUND = 0x10
        private const val LOST_DATA = 0x04
    }
}
