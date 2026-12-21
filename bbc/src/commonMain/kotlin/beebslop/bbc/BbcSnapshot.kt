// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

import beebslop.cpu.StateReader
import beebslop.cpu.StateWriter

/**
 * Everything needed to carry on later where a BBC Micro left off: its
 * [model], whether it has a [discInterface], its [machine] state
 * ([BbcMachine.saveState]), and the tape and discs in it. The ROMs are not
 * included, since every copy of the emulator has them.
 *
 * A host that saves a disc to a file can leave it out ([discs] null) and
 * read the file again, so a disc changed outside the emulator isn't
 * overwritten by an older copy. [notes] are the host's, such as the files
 * the media came from.
 */
class BbcSnapshot(
    val model: BbcModel,
    val discInterface: Boolean,
    val machine: ByteArray,
    val tape: Tape? = null,
    /** Drives 0 and 1. */
    val discs: List<Disc?> = listOf(null, null),
    val notes: Map<String, String> = emptyMap(),
) {
    init {
        require(discs.size == 2)
    }

    fun toBytes(): ByteArray {
        val out = StateWriter()
        for (c in MAGIC) out.byte(c.code)
        out.int(VERSION)
        out.string(model.shortName)
        out.boolean(discInterface)
        out.bytes(machine)
        out.boolean(tape != null)
        tape?.saveState(out)
        for (disc in discs) {
            out.boolean(disc != null)
            disc?.saveState(out)
        }
        out.int(notes.size)
        for ((key, value) in notes) {
            out.string(key)
            out.string(value)
        }
        return out.toByteArray()
    }

    /** Puts the state into [target], a fresh machine of [model] with the tape and discs already in. */
    fun restoreInto(target: BbcMachine) {
        require(target.model == model) { "The saved state is for the ${model.title}, not the ${target.model.title}" }
        target.restoreState(machine)
    }

    companion object {
        private const val MAGIC = "BEEBSTATE"

        /** Changes whenever the layout of any part does; older states are then not read. */
        const val VERSION = 1

        /** Takes [machine]'s state and puts it with [tape], [discs] and [notes]. */
        fun of(machine: BbcMachine, tape: Tape? = null, discs: List<Disc?> = listOf(null, null), notes: Map<String, String> = emptyMap()) =
            BbcSnapshot(machine.model, machine.fdc != null, machine.saveState(), tape, discs, notes)

        /**
         * Reads what [toBytes] wrote.
         * @throws IllegalArgumentException if it isn't a snapshot, is from another version, or is damaged.
         */
        fun parse(bytes: ByteArray): BbcSnapshot {
            val input = StateReader(bytes)
            require(bytes.size > MAGIC.length && MAGIC.all { input.byte() == it.code }) { "Not a Beebslop save state" }
            val version = input.int()
            require(version == VERSION) { "The save state is from another version of Beebslop ($version, not $VERSION)" }
            val model = BbcModel.named(input.string()) ?: throw IllegalArgumentException("The save state is damaged")
            val discInterface = input.boolean()
            val machine = input.bytes()
            val tape = if (input.boolean()) Tape.restoreState(input) else null
            val discs = List(2) { if (input.boolean()) Disc.restoreState(input) else null }
            val notes = LinkedHashMap<String, String>()
            repeat(input.int(0..1000)) { notes[input.string()] = input.string() }
            require(input.atEnd) { "The save state is damaged" }
            return BbcSnapshot(model, discInterface, machine, tape, discs, notes)
        }
    }
}
