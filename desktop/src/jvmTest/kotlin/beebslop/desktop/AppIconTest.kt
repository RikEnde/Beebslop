// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

class AppIconTest {
    @Test
    fun rendersTheDotOwlAtAnySize() {
        val icon = AppIcon.render(512)
        assertEquals(512, icon.width)
        assertEquals(0, icon.getRGB(0, 0) ushr 24, "rounded corners are transparent")
        assertEquals(0xFF000000.toInt(), icon.getRGB(256, 20), "black square")
        // The owl is 68 x 84 units, filling 3/4 of the height: the top left dot spans
        // (0, 0) to (4, 4) of those units, with its corners cut.
        val unit = 512 * 0.75 / 84
        val left = (512 - 68 * unit) / 2
        val top = (512 - 84 * unit) / 2
        fun at(x: Double, y: Double) = icon.getRGB((left + x * unit).toInt(), (top + y * unit).toInt())
        assertEquals(0xFFFFFFFF.toInt(), at(2.0, 2.0), "a dot")
        assertEquals(0xFF000000.toInt(), at(0.5, 0.5), "a cut corner")
        assertEquals(0xFF000000.toInt(), at(6.0, 2.0), "the gap between dots")
        File("build/icon").mkdirs()
        ImageIO.write(icon, "png", File("build/icon/beebslop-512.png"))
    }
}
