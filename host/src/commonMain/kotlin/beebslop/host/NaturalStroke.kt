// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.host

import beebslop.bbc.KeyboardMatrix.Key
import beebslop.bbc.KeyboardText

/**
 * A key press in the Natural layout. A null modifier follows what the host
 * is holding; true or false overrides it while the key is down.
 */
data class NaturalStroke(val key: Key, val shift: Boolean? = null, val control: Boolean? = null) {
    companion object {
        /**
         * Stroke for a [char] the host's keyboard produced, or null if the BBC
         * can't type it. [composed] means Option or AltGr helped to make it, so
         * CTRL must not reach the BBC.
         */
        fun forCharacter(char: Char, composed: Boolean = false): NaturalStroke? {
            val stroke = KeyboardText.forCharacter(char, capsLock = true) ?: return null
            return NaturalStroke(stroke.key, stroke.shift, if (composed) false else null)
        }
    }
}
