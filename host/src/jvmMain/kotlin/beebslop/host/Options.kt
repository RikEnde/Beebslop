// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.host

import beebslop.bbc.BbcModel
import java.io.File
import kotlin.system.exitProcess

const val USAGE = """Usage: beebslop [options]
  --model NAME        A, B, B+64, B+128 or Master (default: B)
  --roms DIR          Directory with the ROMs (default: built in): os.rom,
                      basic.rom and dnfs.rom; bplus/os.rom and bplus/dfs.rom;
                      and master/mos.rom with the Master's paged ROMs
  --cmos FILE         Where the Master's CMOS RAM is kept (default:
                      ~/.beebslop/cmos.bin); a missing file starts with the
                      factory settings. Without a window, only if this is given
  --scale 1|2         Window size; 1 is 704 x 528 (default: 1)
  --screenshot FILE   Run without a window, save a PNG of the picture, then exit
  --disassemble A-B   Run without a window, then print the machine code from hex address
                      A to B, as in --disassemble FFE3-FFF9; with --screenshot, the
                      picture comes from the same run
  --origin ADDR       Number the listing from hex ADDR, for code that is copied there to run
  --frames N          50ths of a second to run before the screenshot or listing (default: 150)
  --break ADDR        Stop at hex ADDR and open the debugger; repeat for more. Without
                      a window (with --disassemble), the run ends there instead and
                      the registers are printed before the listing
  --debug-port N      Let an editor debug .asm sources over the Debug Adapter Protocol
                      on port N of this computer; 0 picks a free one
  --tape FILE         Put a UEF cassette image in the recorder; a BASIC (.bas) or
                      assembler (.asm) source is built onto a tape first
  --run FILE          Put FILE in the recorder as --tape does, load and run its
                      program, with fast loading on. Both also take machine code
                      with its load address in hex, as in hello.bin@1900
  --disc FILE         Put an SSD or DSD disc image in drive 0
  --disc1 FILE        Put an SSD or DSD disc image in drive 1
  --boot              Press SHIFT+BREAK at power-on, to boot the disc in drive 0
  --state FILE        Carry on from a save state made with Machine > Save State As
  --no-dfs            Leave out the Model B's disc interface, even if dnfs.rom is there
  --type TEXT         Type TEXT after boot; \n starts a new line
  --no-sound          Run without sound
  --log-keys          Print each host key event and the BBC key it maps to"""

data class Options(
    val model: BbcModel = BbcModel.DEFAULT,
    /** Null means the ROMs built into the jar. */
    val romDirectory: File? = null,
    /** Where the Master's CMOS RAM is kept. */
    val cmosFile: File? = File(System.getProperty("user.home"), ".beebslop/cmos.bin"),
    /** True if --cmos was given: a headless run only uses and saves the file then. */
    val cmosGiven: Boolean = false,
    val scale: Int = 1,
    val screenshot: File? = null,
    /** Frames to run before the screenshot or the listing. */
    val screenshotFrames: Int = 150,
    /** Addresses to disassemble after running headless, or null. */
    val disassemble: IntRange? = null,
    /** Where the code in [disassemble] runs from, if it is copied there first; null for where it is. */
    val origin: Int? = null,
    /** Breakpoints to set before the machine starts. */
    val breakpoints: List<Int> = emptyList(),
    /** Where an editor can connect to debug programs, or null. */
    val debugPort: Int? = null,
    val logKeys: Boolean = false,
    val sound: Boolean = true,
    val tape: File? = null,
    /** A tape or source to load and run, as `--tape` with the command typed. */
    val run: File? = null,
    val discs: List<File?> = listOf(null, null),
    val boot: Boolean = false,
    val dfs: Boolean = true,
    val typeText: String? = null,
    /** A save state to carry on from. */
    val state: File? = null,
    /** --model was given, so a state to resume must be that model. */
    val modelChosen: Boolean = false,
) {
    /**
     * The window carries on from where Beebslop was last quit, unless these
     * options set up the machine some other way.
     */
    val resumes: Boolean
        get() = state == null && tape == null && run == null && typeText == null && !boot &&
            discs.all { it == null } && screenshot == null && disassemble == null

    companion object {
        fun parse(args: Array<String>): Options {
            var options = Options()
            var i = 0
            fun value(): String = args.getOrNull(++i) ?: throw IllegalArgumentException("${args[i - 1]} needs a value")
            while (i < args.size) {
                options = when (val arg = args[i]) {
                    "--roms" -> options.copy(romDirectory = File(value()))
                    "--model" -> options.copy(modelChosen = true, model = value().let { name ->
                        BbcModel.named(name) ?: throw IllegalArgumentException(
                            "--model must be one of " + BbcModel.entries.joinToString(", ") { it.shortName },
                        )
                    })
                    "--cmos" -> options.copy(cmosFile = File(value()), cmosGiven = true)
                    "--scale" -> options.copy(scale = value().toIntOrNull()?.takeIf { it in 1..2 }
                        ?: throw IllegalArgumentException("--scale must be 1 or 2"))
                    "--screenshot" -> options.copy(screenshot = File(value()))
                    "--frames" -> options.copy(screenshotFrames = value().toIntOrNull()?.takeIf { it > 0 }
                        ?: throw IllegalArgumentException("--frames must be a positive number"))
                    "--log-keys" -> options.copy(logKeys = true)
                    "--no-sound" -> options.copy(sound = false)
                    "--tape" -> options.copy(tape = File(value()))
                    "--run" -> options.copy(run = File(value()))
                    "--disc" -> options.copy(discs = listOf(File(value()), options.discs[1]))
                    "--disc1" -> options.copy(discs = listOf(options.discs[0], File(value())))
                    "--boot" -> options.copy(boot = true)
                    "--state" -> options.copy(state = File(value()))
                    "--no-dfs" -> options.copy(dfs = false)
                    "--type" -> options.copy(typeText = value().replace("\\n", "\n"))
                    "--disassemble" -> options.copy(disassemble = parseRange(value()))
                    "--origin" -> options.copy(origin = address(value())
                        ?: throw IllegalArgumentException("--origin needs a hex address, as in 0E00"))
                    "--debug-port" -> options.copy(debugPort = value().toIntOrNull()?.takeIf { it in 0..0xFFFF }
                        ?: throw IllegalArgumentException("--debug-port must be from 0 to 65535"))
                    "--break" -> options.copy(breakpoints = options.breakpoints + (address(value())
                        ?: throw IllegalArgumentException("--break needs a hex address, as in FFEE")))
                    "--help", "-h" -> {
                        println(USAGE)
                        exitProcess(0)
                    }
                    else -> throw IllegalArgumentException("Unknown option: $arg")
                }
                i++
            }
            if (options.run != null && (options.tape != null || options.typeText != null)) {
                throw IllegalArgumentException("--run puts in its own tape and types its own command: no --tape or --type with it")
            }
            if (options.debugPort != null && (options.disassemble != null || options.screenshot != null)) {
                throw IllegalArgumentException("--debug-port needs the window: no --disassemble or --screenshot with it")
            }
            if (options.state != null && (options.modelChosen || options.discs.any { it != null } ||
                    options.tape != null || options.run != null || !options.dfs)
            ) {
                throw IllegalArgumentException("--state brings its own model, tape and discs: no --model, --tape, --run, --disc or --no-dfs with it")
            }
            if (options.state != null && (options.screenshot != null || options.disassemble != null)) {
                throw IllegalArgumentException("--state needs the window: no --screenshot or --disassemble with it")
            }
            if (options.origin != null && options.disassemble == null) {
                throw IllegalArgumentException("--origin only goes with --disassemble")
            }
            return options
        }

        /** A hex address such as `FFEE`, `$FFEE`, `&FFEE` or `0xFFEE`, or null. */
        private fun address(text: String): Int? =
            text.trim().removePrefix("$").removePrefix("&").removePrefix("0x")
                .toIntOrNull(16)?.takeIf { it in 0..0xFFFF }

        /** `FFE3-FFF9`, or `$FFE3-$FFF9`, in hex; a single address gives one instruction. */
        private fun parseRange(text: String): IntRange {
            val parts = text.split("-")
            val start = address(parts[0])
            val end = if (parts.size == 2) address(parts[1]) else start.takeIf { parts.size == 1 }
            if (start == null || end == null || end < start) {
                throw IllegalArgumentException("--disassemble needs hex addresses START-END, as in FFE3-FFF9")
            }
            return start..end
        }
    }
}
