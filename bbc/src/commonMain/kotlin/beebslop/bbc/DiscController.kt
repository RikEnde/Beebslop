// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.bbc

/** A floppy drive: the disc in it and where its head is. */
class DiscDrive {
    var disc: Disc? = null
    var headTrack: Int = 0
        internal set
}

/**
 * A disc interface: the 8271 of the Model B's ([Fdc8271]) or the WD1770 of
 * the B+ and Master ([Wd1770]), with two drives. Its interrupt line drives
 * the 6502's NMI.
 */
interface DiscController : IoDevice {
    val drives: Array<DiscDrive>

    /** The drive motor is running: the disc light is on. */
    val motorOn: Boolean

    /** A command is using the drive. A save state taken now abandons it, so wait for it to end first. */
    val commandRunning: Boolean

    /** The level on NMI. */
    val interrupt: Boolean

    /** One 2 MHz tick. */
    fun tick()

    /** The machine's reset line. */
    fun reset()
}
