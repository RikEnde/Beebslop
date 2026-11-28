// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import java.awt.Color
import java.awt.Image
import java.awt.RenderingHints
import java.awt.Taskbar
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import javax.swing.JFrame

/**
 * The application icon: the owl of the BBC Computer Literacy Project, which
 * the Model B was made for, as white dots on a black rounded square. The dots sit on a diagonal
 * lattice; each is a square with its corners cut, like the original's. Drawn
 * as shapes at each size rather than scaled from a bitmap, so it stays sharp.
 * The icon file code is adapted from Elkslop's `AppIcon`.
 */
object AppIcon {
    /** The owl, one character per lattice point: 'o' is a dot. Dots sit where row + column is even. */
    private val DOTS = arrayOf(
        "o.o.o.o.o.o.o.o.o",
        ".o.....o.o.....o.",
        "o...o...o...o...o",
        "...o.o.....o.o...",
        "o...o.......o...o",
        ".o.....o.o.....o.",
        "o.o.....o.....o.o",
        ".o.o.........o...",
        "o.o.o.o.o.o.o...o",
        ".o.o.o.o.........",
        "o.o.o.o.o.......o",
        ".o.o.o.o.........",
        "..o.o.o.o.......o",
        "...o.o.o.o.......",
        "....o.o.o.o.....o",
        ".....o.o.o.o.....",
        "......o.o.o.o...o",
        ".......o...o.o...",
        "......o...o...o.o",
        ".o.o.o.o.o.o...o.",
        "................o",
    )

    /** The owl's width and height in units of a quarter of the spacing between rows; each dot is 4 units across. */
    private const val OWL_WIDTH = 68
    private const val OWL_HEIGHT = 84

    /**
     * The icon at [size] x [size] pixels: the owl on a black rounded square,
     * shaped and sized like Elkslop's icon, so they sit alike in the Dock.
     */
    fun render(size: Int): BufferedImage {
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color.BLACK
        val corner = size * 0.36
        g.fill(RoundRectangle2D.Double(0.0, 0.0, size.toDouble(), size.toDouble(), corner, corner))
        // The owl fills 3/4 of the height, centred.
        g.color = Color.WHITE
        val unit = size * 0.75 / OWL_HEIGHT
        val left = (size - OWL_WIDTH * unit) / 2
        val top = (size - OWL_HEIGHT * unit) / 2
        for ((row, line) in DOTS.withIndex()) {
            for ((column, char) in line.withIndex()) {
                if (char != 'o') continue
                val x = left + 4 * column * unit
                val y = top + 4 * row * unit
                g.fill(Rectangle2D.Double(x, y + unit, 4 * unit, 2 * unit))
                g.fill(Rectangle2D.Double(x + unit, y, 2 * unit, 4 * unit))
            }
        }
        g.dispose()
        return image
    }

    /** The icon as PNG bytes at [size] x [size] pixels. */
    fun png(size: Int): ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(render(size), "png", it) }.toByteArray()

    /**
     * Writes the icon for a packaged app: .icns (macOS), .ico (Windows) or .png
     * (Linux), chosen by [file]'s extension. Both containers hold PNG images.
     */
    fun writeFile(file: File) {
        val bytes = when (file.extension.lowercase()) {
            "icns" -> icns()
            "ico" -> ico()
            "png" -> png(512)
            else -> throw IllegalArgumentException("Unknown icon type: ${file.name}")
        }
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    /** Apple icon image: a big-endian "icns" header, then typed PNG entries. */
    private fun icns(): ByteArray {
        // ic11-ic14 and ic10 are the Retina (@2x) versions of 16, 32, 128, 256 and 512.
        // Not icp6: iconutil reads it as 48 pixels.
        val types = listOf(
            "icp4" to 16, "icp5" to 32, "ic07" to 128, "ic08" to 256, "ic09" to 512,
            "ic11" to 32, "ic12" to 64, "ic13" to 256, "ic14" to 512, "ic10" to 1024,
        )
        val entries = ByteArrayOutputStream()
        val out = DataOutputStream(entries)
        for ((type, size) in types) {
            val data = png(size)
            out.writeBytes(type)
            out.writeInt(8 + data.size)
            out.write(data)
        }
        val file = ByteArrayOutputStream()
        DataOutputStream(file).apply {
            writeBytes("icns")
            writeInt(8 + entries.size())
            write(entries.toByteArray())
        }
        return file.toByteArray()
    }

    /** Windows icon: a little-endian directory of PNG images (Vista and later). */
    private fun ico(): ByteArray {
        val images = listOf(16, 32, 48, 64, 128, 256).map { it to png(it) }
        val header = ByteBuffer.allocate(6 + 16 * images.size).order(ByteOrder.LITTLE_ENDIAN)
        header.putShort(0).putShort(1).putShort(images.size.toShort())
        var offset = header.capacity()
        for ((size, data) in images) {
            header.put((size % 256).toByte()).put((size % 256).toByte()) // 0 means 256
            header.put(0).put(0).putShort(1).putShort(32)
            header.putInt(data.size).putInt(offset)
            offset += data.size
        }
        return ByteArrayOutputStream().apply {
            write(header.array())
            for ((_, data) in images) write(data)
        }.toByteArray()
    }

    /** Window icons (title bar, Windows taskbar, Linux docks) and the macOS Dock icon. */
    fun install(frame: JFrame) {
        frame.iconImages = listOf(16, 32, 64, 128, 256).map(::render)
        try {
            val taskbar = Taskbar.getTaskbar()
            if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) taskbar.iconImage = render(512) as Image
        } catch (_: UnsupportedOperationException) {
            // No taskbar on this platform; window icons are enough.
        } catch (_: SecurityException) {
        }
    }
}
