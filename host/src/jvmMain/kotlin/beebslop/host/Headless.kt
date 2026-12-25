// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.host

import beebslop.bbc.BbcMachine
import beebslop.bbc.KeyboardMatrix.Key
import beebslop.bbc.Typist
import beebslop.cpu.Debugger
import beebslop.cpu.Disassembler

/** Frames to wait after power-on before typing: the OS needs about 2 s to boot. */
const val BOOT_FRAMES = 100

/** How long SHIFT is held for SHIFT+BREAK: the OS reads it while it restarts. */
const val SHIFT_BREAK_FRAMES = 25

/** The machine after [runHeadless], and the breakpoint it stopped at, if it did. */
class HeadlessRun(val machine: BbcMachine, val breakpoint: Int?)

/**
 * Builds a machine and runs [Options.screenshotFrames] frames (50ths of a
 * second) as fast as possible, with the tape, discs, boot and text from
 * [options], and on until the text is typed. The tape plays only if the text
 * starts it. Disc changes are not saved.
 *
 * With [Options.breakpoints], the run ends as soon as the CPU is about to
 * execute one of them; the frame count is then the most it runs.
 */
fun runHeadless(roms: Roms, options: Options): HeadlessRun {
    val cmos = options.cmosFile?.takeIf { options.cmosGiven && it.isFile }?.readBytes()
    val machine = roms.newMachine(options.model, cmos)
    machine.rtc?.time = Emulator::hostTime
    val cassette = (options.run ?: options.tape)?.let { Cassette.open(it) }
    cassette?.let { machine.serialUla.tape = it.tape }
    for ((drive, disc) in options.discs.withIndex()) {
        if (disc != null) machine.fdc?.drives?.get(drive)?.disc = DiscFile.load(disc)
    }
    val typist = Typist()
    if (options.boot) typist.enqueueChord(listOf(Key.SHIFT), holdFrames = SHIFT_BREAK_FRAMES) { it.reset() }
    val text = if (options.run != null) cassette!!.runCommand + "\n" else options.typeText
    text?.let { typist.enqueue(it, delayFrames = BOOT_FRAMES) }
    val debugger = Debugger(machine.bus::peek)
    for (address in options.breakpoints) debugger.setBreakpoint(address)
    val cpu = machine.cpu
    var frames = 0
    while (frames < options.screenshotFrames || typist.busy) {
        typist.onFrame(machine)
        val finished = Emulator.runFrame(machine, Frame(machine.clock.ticks), { debugger.active && debugger.shouldStop(cpu) })
        if (!finished) return HeadlessRun(machine, cpu.programCounter)
        frames++
    }
    if (options.cmosGiven) machine.rtc?.let { rtc ->
        options.cmosFile?.let {
            it.absoluteFile.parentFile?.mkdirs()
            it.writeBytes(rtc.ram)
        }
    }
    return HeadlessRun(machine, null)
}

/**
 * A listing of [range] as the CPU sees memory after [runHeadless]: RAM, the
 * paged ROM or the OS, as the paging is then. Reading for it changes nothing.
 * The listing numbers the code from [origin], where it will run once copied.
 */
fun disassemble(machine: BbcMachine, range: IntRange, origin: Int = range.first): String =
    Disassembler(machine.bus::peek, cmos = machine.cpu.cmos).listing(range.first, range.last, origin)
