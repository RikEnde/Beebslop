// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.host

import beebslop.bbc.BbcClock
import beebslop.bbc.BbcModel
import beebslop.bbc.KeyboardMatrix.Key
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The Natural layout on the real ROM: symbols whose SHIFT differs between the keyboards type as the host's do. */
class NaturalKeyboardTest {
    @Test
    fun typesWithShiftInEitherState() {
        val machine = Roms.load(File("../roms")).newMachine(BbcModel.B, discInterface = false)
        val natural = NaturalKeyboard()
        machine.runForSeconds(2.0)
        fun frames(count: Int) = repeat(count) {
            natural.onFrame(machine.keyboard)
            machine.runForTicks(BbcClock.TICKS_PER_SECOND / 50L)
        }
        // Symbols as the window's KeyMapping gives them; letters follow the host's SHIFT.
        fun tap(char: Char, shift: Boolean = false) {
            val stroke = if (char.isLetter()) NaturalStroke(Key.valueOf(char.uppercase())) else NaturalStroke.forCharacter(char)!!
            if (shift) natural.modifier(Key.SHIFT, true)
            natural.keyDown(char.code, stroke)
            frames(3)
            natural.keyUp(char.code)
            if (shift) natural.modifier(Key.SHIFT, false)
            frames(3)
        }
        tap('=')
        tap(':', shift = true)
        tap('@', shift = true)
        tap('"', shift = true)
        tap('{', shift = true)
        tap(']')
        tap('a') // CAPS LOCK is on at power-on.
        tap('A', shift = true)
        assertEquals(">=:@\"{]AA", machine.teletextLines()[5])
    }
}
