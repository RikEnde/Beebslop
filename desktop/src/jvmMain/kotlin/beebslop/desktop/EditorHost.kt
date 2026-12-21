// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import beebslop.bbc.BbcLabels
import beebslop.dap.DapHost
import beebslop.dap.DebugProgram
import beebslop.dap.SourceLine
import beebslop.debugger.DebugTarget
import beebslop.devkit.BuildError
import beebslop.devkit.Devkit
import beebslop.devkit.Program
import java.io.File
import java.io.IOException

/**
 * Lets an editor debug assembler sources on [emulator], for `--debug-port`:
 * builds them with the devkit and runs them from tape, as `--run` does.
 *
 * @param inserted called with each source whose tape goes in the recorder.
 */
class EditorHost(
    private val emulator: Emulator,
    private val inserted: (File) -> Unit = {},
    private val close: () -> Unit = {},
) : DapHost {
    private var built: Pair<File, Program>? = null

    override val target: DebugTarget get() = emulator.debugTarget

    override fun build(source: File): DebugProgram {
        if (!source.extension.equals("asm", ignoreCase = true)) {
            throw IOException("Only assembler sources (.asm) can be debugged, not ${source.name}")
        }
        val program = try {
            Devkit.build(source)
        } catch (e: BuildError) {
            throw IOException(e.message, e)
        }
        built = source to program
        val assembly = program.assembly!!
        return DebugProgram(
            source,
            assembly.lines.map { SourceLine(it.address, it.size, it.line) },
            labels = assembly.symbols.filterKeys { it in assembly.labels },
            constants = assembly.symbols.filterKeys { it !in assembly.labels },
            entry = program.file.exec,
        )
    }

    override fun run() {
        val (source, program) = built ?: return
        val cassette = Cassette.of(program)
        emulator.insertTape(cassette.tape)
        emulator.fastTape = true
        emulator.powerCycle()
        emulator.type(cassette.runCommand + "\n", delayFrames = BOOT_FRAMES)
        inserted(source)
    }

    override fun quit() = close()

    override fun nameOf(address: Int): String? = BbcLabels.forAddress(address)
}
