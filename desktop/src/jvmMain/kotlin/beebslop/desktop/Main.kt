// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import beebslop.bbc.BbcMachine
import beebslop.bbc.BbcModel
import beebslop.cpu.Debugger
import beebslop.cpu.Disassembler
import beebslop.bbc.KeyboardMatrix.Key
import beebslop.bbc.Typist
import beebslop.bbc.Video
import java.awt.GraphicsEnvironment
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.system.exitProcess

/** Frames to wait after power-on before typing: the OS needs about 2 s to boot. */
const val BOOT_FRAMES = 100

/** How long SHIFT is held for SHIFT+BREAK: the OS reads it while it restarts. */
const val SHIFT_BREAK_FRAMES = 25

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
                      program, with fast loading on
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

/**
 * The ROMs (© Acorn), read as each model needs them:
 *
 * | Model | Files |
 * |---|---|
 * | A | `os.rom` (MOS 1.20), `basic.rom` (BASIC II) |
 * | B | as the A, and `dnfs.rom` (DNFS 1.20) for the disc interface |
 * | B+64, B+128 | `bplus/os.rom` (MOS 2.00), `basic.rom`, `bplus/dfs.rom` (DFS 2.26) |
 * | Master 128 | `master/mos.rom` (MOS 3.20) and its paged ROMs: `dfs.rom`, `viewsht.rom`, `edit.rom`, `basic4.rom`, `adfs.rom`, `view.rom`, `terminal.rom` |
 *
 * The build copies them into the jar, so it runs from anywhere; --roms DIR
 * reads them from a directory instead. Without [dfs], or without dnfs.rom,
 * the Model B has no disc interface.
 */
class Roms private constructor(private val directory: File?, private val dfs: Boolean) {
    private val images = HashMap<String, ByteArray>()

    /** The Model B has its disc interface. */
    val hasDfs: Boolean get() = dfs && exists(DFS)

    /** [name], such as `master/mos.rom`, which must be 16 KiB. */
    fun read(name: String): ByteArray = images.getOrPut(name) {
        val (where, bytes) = if (directory == null) {
            val stream = builtIn(name) ?: throw IOException("The built-in $name is missing from the jar")
            "Built-in $name" to stream.use { it.readBytes() }
        } else {
            val file = File(directory, name)
            if (!file.isFile) throw IOException("Missing ${file.absolutePath}")
            // Check before reading, so a wrong file can't be huge.
            if (file.length() != 0x4000L) {
                throw IOException("${file.absolutePath} must be 16 KiB, was ${file.length()} bytes")
            }
            file.absolutePath to file.readBytes()
        }
        if (bytes.size != 0x4000) throw IOException("$where must be 16 KiB, was ${bytes.size} bytes")
        bytes
    }

    private fun builtIn(name: String) = Roms::class.java.getResourceAsStream(RESOURCES + name)

    private fun exists(name: String): Boolean =
        if (directory == null) builtIn(name)?.use { true } == true else File(directory, name).isFile

    /** The OS and the paged ROMs by bank for [model]; throws if one is missing. */
    fun forModel(model: BbcModel): Pair<ByteArray, Map<Int, ByteArray>> = when (model) {
        BbcModel.A -> read("os.rom") to mapOf(15 to read("basic.rom"))
        BbcModel.B -> read("os.rom") to buildMap {
            put(15, read("basic.rom"))
            if (hasDfs) put(14, read(DFS))
        }
        BbcModel.B_PLUS_64, BbcModel.B_PLUS_128 ->
            read("bplus/os.rom") to mapOf(15 to read("basic.rom"), 14 to read("bplus/dfs.rom"))
        BbcModel.MASTER_128 -> read("master/mos.rom") to MASTER_BANKS.mapValues { (_, name) -> read("master/$name") }
    }

    /**
     * A [model] just switched on, with the Master's CMOS RAM from [cmos], or
     * the factory settings if it is null.
     */
    fun newMachine(model: BbcModel = BbcModel.DEFAULT, cmos: ByteArray? = null, discInterface: Boolean = hasDiscs(model)): BbcMachine {
        val (os, paged) = forModel(model)
        // A Model B without its disc interface has no DNFS either.
        val fitted = if (model == BbcModel.B && !discInterface) paged - 14 else paged
        return BbcMachine(model, os, fitted, discInterface = discInterface, cmos = cmos)
    }

    /** [model] has a disc interface: its own 1770, or the Model B's with DNFS. */
    fun hasDiscs(model: BbcModel): Boolean = model.has1770 || model == BbcModel.B && hasDfs

    /**
     * Checks that a [model] with or without a [discInterface] can be made
     * from these ROMs, as a save state needs.
     * @throws IOException saying why not.
     */
    fun check(model: BbcModel, discInterface: Boolean) {
        forModel(model)
        if (model == BbcModel.B && discInterface && !hasDfs) {
            throw IOException(
                "It needs the disc interface: " +
                    (directory?.let { "put $DFS in ${it.path}" } ?: "this build has no $DFS") + ", and don't pass --no-dfs.",
            )
        }
    }

    companion object {
        const val DFS = "dnfs.rom"
        private const val RESOURCES = "/beebslop/roms/"

        /** The Master 128's paged ROMs, as MOS 3.20 has them. */
        val MASTER_BANKS = mapOf(
            9 to "dfs.rom", 10 to "viewsht.rom", 11 to "edit.rom", 12 to "basic4.rom",
            13 to "adfs.rom", 14 to "view.rom", 15 to "terminal.rom",
        )

        /**
         * The ROMs in [directory], or the built-in ones if it is null; [model]'s
         * are read now, so a missing one is reported at once.
         */
        fun load(directory: File?, dfs: Boolean = true, model: BbcModel = BbcModel.DEFAULT): Roms =
            Roms(directory, dfs).also { it.forModel(model) }
    }
}

/** The directory the running jar is in; in the packaged app, Beebslop.app/Contents/app. */
fun jarDirectory(): File? =
    runCatching { File(Roms::class.java.protectionDomain.codeSource.location.toURI()).parentFile }.getOrNull()

/** [name] in the current directory if it is there, else [name] beside the jar, where the packaged app keeps its media. */
private fun mediaDirectory(name: String): File {
    val here = File(name)
    if (here.isDirectory) return here.absoluteFile
    val beside = jarDirectory()?.let { File(it, name) }
    return if (beside?.isDirectory == true) beside else here.absoluteFile
}

/** Where Insert Tape starts browsing. */
fun defaultTapeDirectory(): File = mediaDirectory("tapes")

/** Where Insert Disc starts browsing. */
fun defaultDiscDirectory(): File = mediaDirectory("discs")

/** Where Save State As and Load State start: ~/Documents, or home. */
fun defaultStateDirectory(): File {
    val home = File(System.getProperty("user.home"))
    return File(home, "Documents").takeIf { it.isDirectory } ?: home
}

/** Where Save As starts: [directory], unless it is inside the app; then ~/Documents, or home. */
fun saveDirectory(directory: File): File {
    if (!isBundled(directory)) return directory
    val home = File(System.getProperty("user.home"))
    return File(home, "Documents").takeIf { it.isDirectory } ?: home
}

/**
 * True if [file] is inside the jar's directory, which only holds media in the
 * packaged app. Writing to a disc there would change the signed bundle (macOS
 * then calls the app damaged), and fails anyway in /Applications, so such
 * discs are inserted without a backing file.
 */
fun isBundled(file: File): Boolean {
    val app = jarDirectory()?.canonicalFile ?: return false
    return generateSequence(file.canonicalFile) { it.parentFile }.any { it == app }
}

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

/** Writes [machine]'s picture to [file] as a PNG, as the window shows it at scale 1. */
fun saveScreenshot(machine: BbcMachine, file: File) {
    val view = ScreenPanel.VIEW
    val image = BufferedImage(view.width, view.height, BufferedImage.TYPE_INT_RGB)
    image.setRGB(0, 0, view.width, view.height, machine.video.pixels, view.y * Video.WIDTH + view.x, Video.WIDTH)
    file.absoluteFile.parentFile?.mkdirs()
    ImageIO.write(image, "png", file)
}

/**
 * Swing draws its own cross-platform look (Metal) unless told otherwise. Use the
 * host's instead: Aqua on macOS, Windows on Windows, GTK where available. Must run
 * before any component is made; if the host's look fails to load, Metal stays.
 */
fun useSystemLookAndFeel() {
    if (GraphicsEnvironment.isHeadless()) return
    try {
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName())
    } catch (e: Exception) {
        System.err.println("Keeping Swing's own look: ${e.message}")
    }
}

fun main(args: Array<String>) {
    System.setProperty("apple.awt.application.name", "Beebslop")
    System.setProperty("apple.laf.useScreenMenuBar", "true")
    useSystemLookAndFeel()

    val options = try {
        Options.parse(args)
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        System.err.println(USAGE)
        exitProcess(2)
    }
    val roms = try {
        Roms.load(options.romDirectory, options.dfs, options.model)
    } catch (e: IOException) {
        val message = if (options.romDirectory == null) {
            "${e.message}\n\nThis build is incomplete. Pass --roms DIR with the ROMs for the ${options.model.title}."
        } else {
            "${e.message}\n\nPut the ROMs for the ${options.model.title} in that directory (see --help), " +
                "or leave out --roms to use the built-in ones."
        }
        System.err.println(message)
        if (options.screenshot == null && options.disassemble == null && !GraphicsEnvironment.isHeadless()) {
            JOptionPane.showMessageDialog(null, message, "Beebslop", JOptionPane.ERROR_MESSAGE)
        }
        exitProcess(1)
    }
    if (options.model == BbcModel.A && options.discs.any { it != null }) {
        System.err.println("--disc needs a disc interface, which the Model A doesn't have.")
        exitProcess(2)
    }
    if (options.model == BbcModel.B && !roms.hasDfs && options.discs.any { it != null }) {
        val where = options.romDirectory?.let { "put dnfs.rom in ${it.path}" } ?: "this build has no dnfs.rom"
        System.err.println("--disc needs the disc interface: $where, and don't pass --no-dfs.")
        exitProcess(2)
    }
    if (options.screenshot != null || options.disassemble != null) {
        val run = try {
            runHeadless(roms, options)
        } catch (e: IOException) {
            System.err.println("Couldn't load a tape or disc: ${e.message}")
            exitProcess(1)
        }
        val machine = run.machine
        if (options.breakpoints.isNotEmpty()) {
            println(
                if (run.breakpoint != null) "Breakpoint at %04X: %s".format(run.breakpoint, machine.cpu.state().summary)
                else "No breakpoint reached in ${options.screenshotFrames} frames: ${machine.cpu.state().summary}",
            )
        }
        options.disassemble?.let { println(disassemble(machine, it, options.origin ?: it.first)) }
        options.screenshot?.let {
            saveScreenshot(machine, it)
            println("Saved ${it.path}")
        }
        return
    }
    SwingUtilities.invokeLater { EmulatorWindow(roms, options).show() }
}
