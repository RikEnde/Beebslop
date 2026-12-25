// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import beebslop.bbc.KeyboardMatrix.Key
import beebslop.host.NaturalStroke
import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeyMappingTest {

    @Test
    fun physicalLayoutFollowsMame() {
        assertEquals(Key.CARET, KeyMapping.forKeyCode(KeyEvent.VK_EQUALS))
        assertEquals(Key.COLON, KeyMapping.forKeyCode(KeyEvent.VK_QUOTE))
        assertEquals(Key.UNDERSCORE, KeyMapping.forKeyCode(KeyEvent.VK_BACK_QUOTE))
        assertEquals(Key.AT, KeyMapping.forKeyCode(KeyEvent.VK_BACK_SLASH))
        assertEquals(Key.COPY, KeyMapping.forKeyCode(KeyEvent.VK_END))
        assertEquals(Key.F0, KeyMapping.forKeyCode(KeyEvent.VK_F10))
        assertEquals(Key.F9, KeyMapping.forKeyCode(KeyEvent.VK_F9))
        assertNull(KeyMapping.forKeyCode(KeyMapping.BREAK_KEY), "BREAK is not in the matrix")
    }

    @Test
    fun symbolsOverrideTheHostModifiers() {
        assertEquals(NaturalStroke(Key.MINUS, shift = true), stroke(KeyEvent.VK_EQUALS, '='))
        assertEquals(NaturalStroke(Key.COLON, shift = false), stroke(KeyEvent.VK_SEMICOLON, ':'))
        assertEquals(NaturalStroke(Key.AT, shift = false), stroke(KeyEvent.VK_2, '@'))
        assertEquals(NaturalStroke(Key.DIGIT_3, shift = true), stroke(KeyEvent.VK_3, '#'))
        assertEquals(NaturalStroke(Key.UNDERSCORE, shift = true), stroke(KeyEvent.VK_3, '£'))
    }

    @Test
    fun lettersAndControlKeysFollowTheHostModifiers() {
        assertEquals(NaturalStroke(Key.A), stroke(KeyEvent.VK_A, 'a'))
        assertEquals(NaturalStroke(Key.A), stroke(KeyEvent.VK_A, 'A'))
        assertEquals(NaturalStroke(Key.G), stroke(KeyEvent.VK_G, '\u0007', control = true))
        assertEquals(NaturalStroke(Key.RETURN), stroke(KeyEvent.VK_ENTER, '\n'))
        assertEquals(NaturalStroke(Key.F1), stroke(KeyEvent.VK_F1, KeyEvent.CHAR_UNDEFINED))
    }

    @Test
    fun optionComposedSymbolsDropCtrl() {
        // German Mac layout: Option+5 is [. US Mac layout: Option+A is å.
        assertEquals(NaturalStroke(Key.LEFT_BRACKET, shift = false, control = false), stroke(KeyEvent.VK_5, '[', alt = true))
        assertEquals(NaturalStroke(Key.A), stroke(KeyEvent.VK_A, 'å', alt = true))
    }

    @Test
    fun charactersTheBbcLacksDoNothing() {
        assertNull(stroke(KeyEvent.VK_2, 'é'))
        assertNull(stroke(KeyEvent.VK_BACK_QUOTE, '`'))
        assertNull(stroke(KeyEvent.VK_ALT, KeyEvent.CHAR_UNDEFINED), "Option is for composing")
    }

    @Test
    fun deadKeysTypeTheirSymbol() {
        assertEquals(NaturalStroke(Key.CARET, shift = false), stroke(KeyEvent.VK_DEAD_CIRCUMFLEX, KeyEvent.CHAR_UNDEFINED))
        assertEquals(NaturalStroke(Key.E), stroke(KeyEvent.VK_E, 'é'))
    }

    private fun stroke(keyCode: Int, char: Char, control: Boolean = false, alt: Boolean = false) =
        KeyMapping.naturalStroke(keyCode, char, control, alt)
}
