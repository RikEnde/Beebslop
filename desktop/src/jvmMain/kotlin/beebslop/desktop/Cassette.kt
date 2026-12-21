// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import beebslop.bbc.Tape
import beebslop.devkit.BuildError
import beebslop.devkit.Devkit
import beebslop.devkit.Program
import java.io.File
import java.io.IOException

/** A tape to put in the recorder, and what to type to run the program on it. Adapted from Elkslop's `Cassette`. */
class Cassette(val tape: Tape, val runCommand: String) {
    companion object {
        /**
         * Selects the tape filing system. The disc interface, there by default,
         * starts the machine on disc; without it, the tape is already selected
         * and this does nothing.
         */
        const val SELECT_TAPE = "*TAPE"

        /**
         * [file] as a tape. A BBC BASIC (.bas) or assembler (.asm) source is
         * built onto a tape first, and runs with `CHAIN"NAME"`, or `*LOAD NAME`
         * and `CALL`; anything else is read as a UEF image, and runs with
         * `CHAIN""`, which loads the first program on the tape. Each command
         * starts with `*TAPE`.
         *
         * @throws IOException if the file can't be read, built or isn't a tape.
         */
        fun open(file: File): Cassette {
            if (file.extension.lowercase() !in Devkit.SOURCE_EXTENSIONS) {
                return Cassette(TapeFile.load(file), "$SELECT_TAPE\nCHAIN\"\"")
            }
            val program = try {
                Devkit.build(file)
            } catch (e: BuildError) {
                throw IOException(e.message, e)
            }
            return of(program)
        }

        /** [program] on a tape of its own. */
        fun of(program: Program) =
            Cassette(Tape.parse(Devkit.tape(listOf(program))), "$SELECT_TAPE\n" + program.file.runCommand)
    }
}
