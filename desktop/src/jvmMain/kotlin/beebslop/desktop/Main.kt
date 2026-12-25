// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import beebslop.bbc.BbcMachine
import beebslop.bbc.BbcModel
import beebslop.bbc.Video
import beebslop.host.Options
import beebslop.host.Roms
import beebslop.host.USAGE
import beebslop.host.disassemble
import beebslop.host.runHeadless
import java.awt.GraphicsEnvironment
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.system.exitProcess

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
