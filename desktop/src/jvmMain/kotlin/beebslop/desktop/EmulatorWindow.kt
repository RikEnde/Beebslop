// SPDX-FileCopyrightText: 2026 The Beebslop contributors
// SPDX-License-Identifier: BSD-3-Clause

package beebslop.desktop

import beebslop.bbc.BbcLabels
import beebslop.bbc.BbcModel
import beebslop.bbc.BbcSnapshot
import beebslop.bbc.Disc
import beebslop.bbc.KeyboardMatrix.Key
import beebslop.bbc.KeyboardText
import beebslop.bbc.Tape
import beebslop.dap.DapServer
import beebslop.debugger.DebuggerWindow
import beebslop.host.BOOT_FRAMES
import beebslop.host.Cassette
import beebslop.host.DiscFile
import beebslop.host.EditorHost
import beebslop.host.Emulator
import beebslop.host.Options
import beebslop.host.Roms
import beebslop.host.StateFile
import beebslop.host.TapeFile
import beebslop.host.defaultDiscDirectory
import beebslop.host.defaultStateDirectory
import beebslop.host.defaultTapeDirectory
import beebslop.host.isBundled
import beebslop.host.saveDirectory
import java.awt.BorderLayout
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.desktop.QuitStrategy
import java.awt.event.ActionEvent
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.InputEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import java.io.IOException
import javax.swing.AbstractAction
import javax.swing.ButtonGroup
import javax.swing.JCheckBoxMenuItem
import javax.swing.JFrame
import javax.swing.JMenu
import javax.swing.JMenuBar
import javax.swing.JMenuItem
import javax.swing.JOptionPane
import javax.swing.JRadioButtonMenuItem
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import kotlin.system.exitProcess

/** The emulator window: the picture, the keyboard and the menus. */
class EmulatorWindow(private val roms: Roms, private val options: Options) : Emulator.Listener {
    /** The model running now. */
    @Volatile private var model = options.model
    private val emulator = Emulator(machineMaker(model), options.sound, this, options.cmosFile)
    private lateinit var discMenu: JMenu
    private val modelItems = HashMap<BbcModel, JRadioButtonMenuItem>()
    private val frame = JFrame()
    private val screen = ScreenPanel(emulator)
    private val isMac = System.getProperty("os.name").startsWith("Mac")
    private val pauseItem = JCheckBoxMenuItem("Pause")
    private var naturalLayout = false
    @Volatile private var capsLock = false
    @Volatile private var shiftLock = false
    @Volatile private var motorRunning = false
    private var tapeName: String? = null
    private lateinit var fastLoadingItem: JCheckBoxMenuItem
    private val discNames = arrayOfNulls<String>(2)
    private val writeProtectItems = Array(2) { JCheckBoxMenuItem("Write Protect") }
    @Volatile private var discMotor = false

    /** The machine running now has a disc interface. */
    private var discInterface = roms.hasDiscs(model)

    /** Save the machine on quitting, to carry on from next time; off after Delete Resume State. */
    private var saveOnQuit = true

    /** Where Save State As and Load State last looked. */
    private var stateDirectory: File? = null
    private val debuggerWindow by lazy {
        DebuggerWindow(emulator.debugTarget, "Beebslop Debugger", BbcLabels::forAddress, AppIcon::install)
    }

    fun show() {
        frame.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        frame.addWindowListener(object : WindowAdapter() {
            override fun windowClosed(e: WindowEvent) {
                emulator.stop()
                saveResumeState()
                exitProcess(0)
            }
        })
        // Quitting from the menu bar or the Dock closes the window, so the discs and the state are saved.
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_QUIT_STRATEGY)) {
            Desktop.getDesktop().setQuitStrategy(QuitStrategy.CLOSE_ALL_WINDOWS)
        }
        AppIcon.install(frame)
        frame.jMenuBar = createMenuBar()
        frame.contentPane.add(screen, BorderLayout.CENTER)
        screen.scale = options.scale
        screen.addKeyListener(keyListener)
        screen.addFocusListener(object : FocusAdapter() {
            // Keys released while another window has focus never reach us.
            override fun focusLost(e: FocusEvent) = emulator.releaseAll()
        })
        updateTitle()
        frame.pack()
        frame.setLocationRelativeTo(null)
        frame.isVisible = true
        screen.requestFocusInWindow()
        for (address in options.breakpoints) emulator.setBreakpoint(address, true)
        options.state?.let { loadState(it) }
        if (options.resumes) resumeFrom(StateFile.resumeFile())
        options.tape?.let { insertTape(it) }
        for ((drive, file) in options.discs.withIndex()) if (file != null) insertDisc(drive, file)
        if (options.boot) emulator.pressBreakWith(Key.SHIFT)
        options.typeText?.let { emulator.type(it, delayFrames = BOOT_FRAMES) }
        options.run?.let { file ->
            insertTape(file)?.let { cassette ->
                fastLoadingItem.isSelected = true
                emulator.fastTape = true
                emulator.type(cassette.runCommand + "\n", delayFrames = BOOT_FRAMES)
                updateTitle()
            }
        }
        emulator.start()
        options.debugPort?.let { startDebugServer(it) }
    }

    /** Waits for an editor, and says where on standard output, which tells the editor that it can connect. */
    private fun startDebugServer(port: Int) {
        val host = EditorHost(
            emulator,
            inserted = { source ->
                SwingUtilities.invokeLater {
                    tapeName = source.name
                    fastLoadingItem.isSelected = true
                    updateTitle()
                }
            },
            close = { SwingUtilities.invokeLater { frame.dispose() } },
        )
        try {
            val server = DapServer(port, host)
            server.start()
            println("DAP server listening at: 127.0.0.1:${server.port}")
        } catch (e: IOException) {
            System.err.println("Couldn't listen on port $port: ${e.message}")
            JOptionPane.showMessageDialog(frame, "Couldn't listen for an editor on port $port:\n${e.message}", "Beebslop", JOptionPane.ERROR_MESSAGE)
        }
    }

    override fun frameReady(frameCount: Long) = screen.repaint()

    override fun stopped(error: Throwable) {
        SwingUtilities.invokeLater {
            pauseItem.isSelected = true
            updateTitle()
            JOptionPane.showMessageDialog(
                frame,
                "The emulated machine stopped:\n${error.message ?: error}\n\n" +
                    "Use Machine > Power Cycle to restart, or BREAK (F12) to reset.",
                "Beebslop",
                JOptionPane.ERROR_MESSAGE,
            )
        }
    }

    override fun motorChanged(on: Boolean) {
        motorRunning = on
        SwingUtilities.invokeLater { updateTitle() }
    }

    override fun discMotorChanged(on: Boolean) {
        discMotor = on
        SwingUtilities.invokeLater { updateTitle() }
    }

    override fun discSaveFailed(drive: Int, file: File, error: IOException) {
        SwingUtilities.invokeLater {
            JOptionPane.showMessageDialog(
                frame,
                "Couldn't save drive $drive's disc to ${file.name}:\n${error.message ?: error}\n\n" +
                    "Changes are no longer saved automatically. Use Disc > Drive $drive > Save Disc As to keep them.",
                "Beebslop",
                JOptionPane.ERROR_MESSAGE,
            )
        }
    }

    override fun pausedChanged(paused: Boolean) {
        SwingUtilities.invokeLater {
            pauseItem.isSelected = paused
            updateTitle()
        }
    }

    override fun debuggerStopped() {
        SwingUtilities.invokeLater { debuggerWindow.show() }
    }

    override fun ledsChanged(capsLock: Boolean, shiftLock: Boolean) {
        this.capsLock = capsLock
        this.shiftLock = shiftLock
        SwingUtilities.invokeLater { updateTitle() }
    }

    private fun log(e: KeyEvent, result: Any?) {
        if (!options.logKeys) return
        val char = if (e.keyChar == KeyEvent.CHAR_UNDEFINED) "undefined" else "'${e.keyChar}' U+%04X".format(e.keyChar.code)
        val kind = when (e.id) {
            KeyEvent.KEY_PRESSED -> "pressed "
            KeyEvent.KEY_RELEASED -> "released"
            else -> "typed   "
        }
        println(
            "$kind ${KeyEvent.getKeyText(e.keyCode)} (code ${e.keyCode}, location ${e.keyLocation}) char $char " +
                "modifiers [${InputEvent.getModifiersExText(e.modifiersEx)}] -> ${result ?: "nothing"}" +
                if (naturalLayout) "  [natural]" else "",
        )
    }

    private val keyListener = object : KeyAdapter() {
        override fun keyTyped(e: KeyEvent) = log(e, null)

        override fun keyPressed(e: KeyEvent) {
            if (options.logKeys) {
                log(e, if (naturalLayout) {
                    KeyMapping.naturalModifier(e.keyCode)
                        ?: KeyMapping.naturalStroke(e.keyCode, e.keyChar, e.isControlDown, e.isAltDown || e.isAltGraphDown)
                } else {
                    KeyMapping.forKeyCode(e.keyCode)
                })
            }
            // Leave Command shortcuts to the menu bar.
            if (e.isMetaDown) return
            e.consume()
            // Handled here, not as a menu accelerator, so CTRL/SHIFT+BREAK work:
            // the OS reads those keys from the matrix while it restarts.
            if (e.keyCode == KeyMapping.BREAK_KEY) {
                resume()
                emulator.pressBreak()
                return
            }
            if (e.keyCode == KeyEvent.VK_CAPS_LOCK) {
                hostCapsLock(down = true)
                return
            }
            if (naturalLayout) {
                val modifier = KeyMapping.naturalModifier(e.keyCode)
                if (modifier != null) {
                    emulator.naturalModifier(modifier, down = true)
                } else {
                    val stroke = KeyMapping.naturalStroke(e.keyCode, e.keyChar, e.isControlDown, e.isAltDown || e.isAltGraphDown)
                    if (stroke != null) emulator.naturalKeyDown(e.keyCode, stroke)
                }
                return
            }
            KeyMapping.forKeyCode(e.keyCode)?.let(emulator::press)
        }

        override fun keyReleased(e: KeyEvent) {
            log(e, null)
            e.consume()
            if (e.keyCode == KeyEvent.VK_CAPS_LOCK) {
                hostCapsLock(down = false)
                return
            }
            if (naturalLayout) {
                val modifier = KeyMapping.naturalModifier(e.keyCode)
                if (modifier != null) emulator.naturalModifier(modifier, down = false) else emulator.naturalKeyUp(e.keyCode)
                return
            }
            KeyMapping.forKeyCode(e.keyCode)?.let(emulator::release)
        }
    }

    /**
     * The host's Caps Lock is a toggle. On macOS, Java reports a press when it
     * turns on and a release when it turns off, so each event is one press of
     * the key: tap CAPS LOCK for either. Elsewhere it reports both for each press.
     */
    private fun hostCapsLock(down: Boolean) {
        when {
            isMac -> emulator.tap(Key.CAPS_LOCK)
            down -> emulator.press(Key.CAPS_LOCK)
            else -> emulator.release(Key.CAPS_LOCK)
        }
    }

    private fun setNaturalLayout(natural: Boolean) {
        naturalLayout = natural
        // Keys held now would never be released by the other layout's handling.
        emulator.releaseAll()
        updateTitle()
        screen.requestFocusInWindow()
    }

    private fun createMenuBar() = JMenuBar().apply {
        add(JMenu("Machine").apply {
            pauseItem.accelerator = shortcut(KeyEvent.VK_P)
            pauseItem.addActionListener {
                emulator.paused = pauseItem.isSelected
                updateTitle()
            }
            add(pauseItem)
            add(item("Power Cycle", null) {
                resume()
                emulator.powerCycle()
            })
            add(JMenu("Restart As").apply {
                val group = ButtonGroup()
                for (m in BbcModel.entries) {
                    val choice = JRadioButtonMenuItem(m.title + if (m == BbcModel.DEFAULT) " (default)" else "", m == this@EmulatorWindow.model)
                    choice.addActionListener { changeModel(m) }
                    group.add(choice)
                    add(choice)
                    modelItems[m] = choice
                }
            })
            addSeparator()
            add(item("Save State As...", null) { saveStateAs() })
            add(item("Load State...", null) { chooseState() })
            add(item("Delete Resume State...", null) { deleteResumeState() })
            addSeparator()
            add(JCheckBoxMenuItem("Sound", options.sound).apply {
                isEnabled = options.sound
                addActionListener { emulator.volume = if (isSelected) 1f else 0f }
            })
            if (!isMac) {
                addSeparator()
                add(item("Quit", null) { frame.dispose() })
            }
        })
        add(JMenu("Edit").apply {
            add(item("Paste as Typing", shortcut(KeyEvent.VK_V)) { pasteClipboard() })
            add(item("Stop Typing", null) { emulator.cancelTyping() })
        })
        add(createKeysMenu())
        add(JMenu("Tape").apply {
            add(item("Insert Tape...", shortcut(KeyEvent.VK_O)) { chooseTape() })
            add(item("New Blank Tape", null) {
                emulator.insertTape(Tape.blank())
                tapeName = BLANK_TAPE
                updateTitle()
            })
            add(item("Save Tape As...", shortcut(KeyEvent.VK_S)) { saveTape() })
            addSeparator()
            add(item("Rewind", null) { emulator.rewindTape() })
            add(item("Eject", null) {
                emulator.ejectTape()
                tapeName = null
                updateTitle()
            })
            addSeparator()
            add(JCheckBoxMenuItem("Fast Loading").apply {
                toolTipText = "Run flat out while the cassette motor runs, instead of at 1200 baud"
                addActionListener {
                    emulator.fastTape = isSelected
                    updateTitle()
                }
            }.also { fastLoadingItem = it })
        })
        add(JMenu("Disc").apply {
            discMenu = this
            updateDiscMenu()
            for (drive in 0..1) add(createDriveMenu(drive))
        })
        add(JMenu("Debug").apply {
            // Cmd+D (Ctrl+Shift+D) is Insert Disc here, so the debugger has B.
            add(item("Debugger...", shortcut(KeyEvent.VK_B)) { debuggerWindow.show() })
            add(item("Break into Debugger", null) {
                emulator.paused = true
                pauseItem.isSelected = true
                updateTitle()
                debuggerWindow.show()
            })
        })
        add(JMenu("View").apply {
            val group = ButtonGroup()
            for (scale in 1..2) {
                val choice = JRadioButtonMenuItem("${scale}x", scale == options.scale)
                choice.accelerator = shortcut(KeyEvent.VK_0 + scale)
                choice.addActionListener {
                    screen.scale = scale
                    frame.pack()
                }
                group.add(choice)
                add(choice)
            }
        })
        add(JMenu("Help").apply {
            add(item("Keyboard", null) { showKeyboardHelp() })
        })
    }

    /** One drive. Its second side, on a double-sided disc, is drive [drive] + 2 to DFS. */
    private fun createDriveMenu(drive: Int) = JMenu("Drive $drive").apply {
        add(item("Insert Disc...", if (drive == 0) shortcut(KeyEvent.VK_D) else null) { chooseDisc(drive) })
        add(JMenu("New Blank Disc").apply {
            add(item("Single-Sided (.ssd)", null) { insertBlank(drive, 1) })
            add(item("Double-Sided (.dsd)", null) { insertBlank(drive, 2) })
        })
        add(item("Save Disc As...", null) { saveDisc(drive) })
        addSeparator()
        add(writeProtectItems[drive].apply {
            toolTipText = "Writes fail with \"Disk read only\", like a disc with its notch covered"
            addActionListener { emulator.setWriteProtected(drive, isSelected) }
        })
        add(item("Eject", null) {
            emulator.ejectDisc(drive)
            discNames[drive] = null
            writeProtectItems[drive].isSelected = false
            updateTitle()
        })
    }

    /** BBC keys a host keyboard lacks, or that need a held modifier. */
    private fun createKeysMenu() = JMenu("Keys").apply {
        add(item("BREAK  (F12)", null) {
            resume()
            emulator.pressBreak()
        })
        add(item("CTRL + BREAK  (cold start)", null) {
            resume()
            emulator.pressBreakWith(Key.CTRL)
        })
        add(item("SHIFT + BREAK  (boot)", null) {
            resume()
            emulator.pressBreakWith(Key.SHIFT)
        })
        addSeparator()
        add(item("COPY  (End)", null) { emulator.tap(Key.COPY) })
        add(item("CAPS LOCK  (Caps Lock, or Option/Alt)", null) { emulator.tap(Key.CAPS_LOCK) })
        add(item("SHIFT LOCK", null) { emulator.tap(Key.SHIFT_LOCK) })
        add(item("ESCAPE  (Esc)", null) { emulator.tap(Key.ESCAPE) })
        add(item("\\", null) { emulator.tap(Key.BACKSLASH) })
        add(item("|", null) { emulator.tap(Key.SHIFT, Key.BACKSLASH) })
        addSeparator()
        add(JMenu("Function Keys").apply {
            for (n in 0..9) {
                val host = if (n == 0) "F10" else "F$n"
                add(item("f$n  ($host)", null) { emulator.tap(KeyboardText.functionKey(n)) })
            }
        })
        addSeparator()
        add(JMenu("Keyboard Layout").apply {
            val group = ButtonGroup()
            add(JRadioButtonMenuItem("Physical (for games)", true).also { choice ->
                choice.toolTipText = "Keys press the BBC key in the same place, so symbols follow the BBC"
                choice.addActionListener { setNaturalLayout(false) }
                group.add(choice)
            })
            add(JRadioButtonMenuItem("Natural (for typing)").also { choice ->
                choice.toolTipText = "Keys type the character your own keyboard layout produces"
                choice.addActionListener { setNaturalLayout(true) }
                group.add(choice)
            })
        })
    }

    private fun item(title: String, key: KeyStroke?, action: () -> Unit) =
        JMenuItem(object : AbstractAction(title) {
            override fun actionPerformed(e: ActionEvent) = action()
        }).apply { accelerator = key }

    /** Command on macOS. Ctrl+Shift elsewhere, so plain Ctrl stays the BBC's. */
    private fun shortcut(keyCode: Int): KeyStroke = KeyStroke.getKeyStroke(
        keyCode,
        if (isMac) InputEvent.META_DOWN_MASK else InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK,
    )

    private fun resume() {
        emulator.paused = false
        pauseItem.isSelected = false
        updateTitle()
    }

    /** Makes [model] machines; with --no-dfs, the Model B has no disc interface. */
    private fun machineMaker(model: BbcModel): (ByteArray?) -> beebslop.bbc.BbcMachine = { cmos -> roms.newMachine(model, cmos) }

    /** Switch off and start again as [newModel], with the same tape and discs. */
    private fun changeModel(newModel: BbcModel) {
        if (newModel == model) return
        try {
            roms.forModel(newModel)
        } catch (e: IOException) {
            JOptionPane.showMessageDialog(frame, "Can't start a ${newModel.title}:\n${e.message}", "Beebslop", JOptionPane.ERROR_MESSAGE)
            modelItems[model]?.isSelected = true
            return
        }
        model = newModel
        discInterface = roms.hasDiscs(newModel)
        resume()
        emulator.changeMachine(machineMaker(newModel))
        updateDiscMenu()
        updateTitle()
    }

    private fun updateDiscMenu() {
        val available = discInterface
        discMenu.isEnabled = available
        discMenu.toolTipText = when {
            available -> null
            model == BbcModel.A -> "The Model A has no disc interface"
            else -> "No disc interface: put dnfs.rom in the ROM directory"
        }
    }

    private fun updateTitle() {
        frame.title = "Beebslop - BBC Micro ${model.title}" +
            (if (capsLock) "  [CAPS]" else "") +
            (if (shiftLock) "  [SHIFT LOCK]" else "") +
            (if (naturalLayout) "  [NATURAL]" else "") +
            (tapeName?.let { "  [$it]" } ?: "") +
            (if (emulator.fastTape) "  [FAST]" else "") +
            (if (motorRunning) "  [MOTOR]" else "") +
            discNames.withIndex().joinToString("") { (drive, name) -> name?.let { "  [$drive: $it]" } ?: "" } +
            (if (discMotor) "  [DISC]" else "") +
            (if (emulator.paused) "  (paused)" else "")
    }

    // ---------------------------------------------------------------- save states

    /** The names of the media, so a restored state shows them as they were. */
    private fun stateNotes(): Map<String, String> = buildMap {
        tapeName?.let { put(TAPE_NOTE, it) }
        for (i in 0..1) discNames[i]?.let { put(discNote(i), it) }
    }

    /** On quitting: saves the machine to carry on from next time. Its discs stay in their files. */
    private fun saveResumeState() {
        if (!saveOnQuit) return
        val file = StateFile.resumeFile()
        try {
            StateFile.save(emulator.snapshotAfterStop(stateNotes(), embedDiscs = false), file)
        } catch (e: Exception) {
            System.err.println("Couldn't save the state to resume from in ${file.path}: ${e.message ?: e}")
        }
    }

    /**
     * At start: carries on from [file], if there is one and it fits the
     * options. A state that can't be read is left, to be replaced on quitting.
     */
    private fun resumeFrom(file: File) {
        if (!file.isFile) return
        val snapshot = try {
            StateFile.load(file)
        } catch (e: IOException) {
            System.err.println("Starting afresh: couldn't resume from ${file.path}: ${e.message ?: e}")
            return
        }
        if (options.modelChosen && snapshot.model != options.model) return
        if (!options.dfs && snapshot.model == BbcModel.B && snapshot.discInterface) return
        restoreSnapshot(snapshot, file.name)
    }

    private fun saveStateAs() {
        val dialog = FileDialog(frame, "Save State As", FileDialog.SAVE)
        dialog.directory = (stateDirectory ?: defaultStateDirectory()).path
        val media = discNames[0]?.takeIf { !it.startsWith("blank ") } ?: tapeName?.takeIf { it != BLANK_TAPE }
        dialog.file = (media?.substringBeforeLast('.') ?: "beebslop") + ".${StateFile.EXTENSION}"
        dialog.isVisible = true
        val name = dialog.file
        screen.requestFocusInWindow()
        if (name == null) return
        stateDirectory = File(dialog.directory)
        val file = File(dialog.directory, if (name.contains('.')) name else "$name.${StateFile.EXTENSION}")
        // A named state keeps copies of its discs, so it can be loaded however the disc files change.
        emulator.snapshot(stateNotes(), embedDiscs = true) { snapshot ->
            SwingUtilities.invokeLater {
                try {
                    StateFile.save(snapshot, file)
                } catch (e: IOException) {
                    JOptionPane.showMessageDialog(frame, "Couldn't save ${file.name}:\n${e.message ?: e}", "Save State As", JOptionPane.ERROR_MESSAGE)
                }
            }
        }
    }

    private fun chooseState() {
        val dialog = FileDialog(frame, "Load State", FileDialog.LOAD)
        dialog.directory = (stateDirectory ?: defaultStateDirectory()).path
        dialog.isVisible = true
        val name = dialog.file
        screen.requestFocusInWindow()
        if (name == null) return
        stateDirectory = File(dialog.directory)
        loadState(File(dialog.directory, name))
    }

    private fun loadState(file: File) {
        val snapshot = try {
            StateFile.load(file)
        } catch (e: IOException) {
            JOptionPane.showMessageDialog(frame, "Couldn't load ${file.name}:\n${e.message ?: e}", "Load State", JOptionPane.ERROR_MESSAGE)
            return
        }
        restoreSnapshot(snapshot, file.name)
    }

    /** Swaps the running machine and its media for [snapshot]'s, from the file called [name]. */
    private fun restoreSnapshot(snapshot: BbcSnapshot, name: String) {
        try {
            roms.check(snapshot.model, snapshot.discInterface)
        } catch (e: IOException) {
            JOptionPane.showMessageDialog(frame, "Can't carry on from $name on the ${snapshot.model.title}:\n${e.message}", "Load State", JOptionPane.ERROR_MESSAGE)
            return
        }
        val maker: (ByteArray?) -> beebslop.bbc.BbcMachine = { cmos -> roms.newMachine(snapshot.model, cmos, snapshot.discInterface) }
        emulator.restore(snapshot, maker) { missing, error ->
            SwingUtilities.invokeLater {
                if (error != null) {
                    JOptionPane.showMessageDialog(frame, "Couldn't carry on from $name:\n${error.message ?: error}", "Load State", JOptionPane.ERROR_MESSAGE)
                    return@invokeLater
                }
                model = snapshot.model
                discInterface = snapshot.discInterface
                modelItems[model]?.isSelected = true
                val notes = snapshot.notes
                tapeName = if (snapshot.tape != null) notes[TAPE_NOTE] ?: "tape" else null
                for (i in 0..1) {
                    val inDrive = snapshot.discs[i] != null || notes.containsKey("disc$i.file") && notes["disc$i.file"] !in missing
                    discNames[i] = if (inDrive) notes[discNote(i)] ?: "disc" else null
                    writeProtectItems[i].isSelected = inDrive &&
                        (snapshot.discs[i]?.writeProtected ?: (notes["disc$i.protected"] == "true"))
                }
                updateDiscMenu()
                resume()
                if (missing.isNotEmpty()) {
                    JOptionPane.showMessageDialog(
                        frame,
                        "These discs couldn't be read, so their drives are empty:\n" + missing.joinToString("\n"),
                        "Load State",
                        JOptionPane.WARNING_MESSAGE,
                    )
                }
            }
        }
    }

    private fun deleteResumeState() {
        val answer = JOptionPane.showConfirmDialog(
            frame,
            "Beebslop saves the machine when you quit, and carries on from there next time.\n" +
                "Delete that saved state? Nothing will be saved when you quit this time,\n" +
                "so Beebslop starts afresh next time. States saved with Save State As stay.",
            "Delete Resume State",
            JOptionPane.OK_CANCEL_OPTION,
        )
        screen.requestFocusInWindow()
        if (answer != JOptionPane.OK_OPTION) return
        saveOnQuit = false
        val file = StateFile.resumeFile()
        if (file.exists() && !file.delete()) {
            JOptionPane.showMessageDialog(frame, "Couldn't delete ${file.path}.", "Delete Resume State", JOptionPane.ERROR_MESSAGE)
        }
    }

    private fun chooseTape() {
        val dialog = FileDialog(frame, "Insert Tape", FileDialog.LOAD)
        dialog.directory = defaultTapeDirectory().path
        dialog.isVisible = true
        val name = dialog.file
        if (name != null) insertTape(File(dialog.directory, name))
        screen.requestFocusInWindow()
    }

    /** Puts [file] in the recorder, building it first if it is a source; null, after saying why, if it can't. */
    private fun insertTape(file: File): Cassette? {
        return try {
            Cassette.open(file).also {
                emulator.insertTape(it.tape)
                tapeName = file.name
                updateTitle()
            }
        } catch (e: IOException) {
            JOptionPane.showMessageDialog(frame, "Couldn't load ${file.name}:\n${e.message ?: e}", "Insert Tape", JOptionPane.ERROR_MESSAGE)
            null
        }
    }

    private fun chooseDisc(drive: Int) {
        val dialog = FileDialog(frame, "Insert Disc in Drive $drive", FileDialog.LOAD)
        dialog.directory = defaultDiscDirectory().path
        dialog.isVisible = true
        val name = dialog.file
        if (name != null) insertDisc(drive, File(dialog.directory, name))
        screen.requestFocusInWindow()
    }

    private fun insertDisc(drive: Int, file: File) {
        try {
            val disc = DiscFile.load(file)
            // A disc inside the app keeps its changes in memory until Save Disc As.
            emulator.insertDisc(drive, disc, file.takeUnless(::isBundled))
            discNames[drive] = file.name
            writeProtectItems[drive].isSelected = disc.writeProtected
            updateTitle()
        } catch (e: IOException) {
            JOptionPane.showMessageDialog(frame, "Couldn't load ${file.name}:\n${e.message ?: e}", "Insert Disc", JOptionPane.ERROR_MESSAGE)
        }
    }

    private fun insertBlank(drive: Int, sides: Int) {
        emulator.insertDisc(drive, Disc.blank(sides), null)
        discNames[drive] = if (sides == 2) "blank .dsd" else "blank .ssd"
        writeProtectItems[drive].isSelected = false
        updateTitle()
    }

    /** Writes the disc to a file, which then keeps receiving its changes. */
    private fun saveDisc(drive: Int) {
        val dialog = FileDialog(frame, "Save Drive $drive's Disc As", FileDialog.SAVE)
        dialog.directory = saveDirectory(defaultDiscDirectory()).path
        dialog.file = discNames[drive]?.takeIf { it.endsWith(".ssd") || it.endsWith(".dsd") } ?: "disc.ssd"
        dialog.isVisible = true
        val name = dialog.file
        if (name == null) {
            screen.requestFocusInWindow()
            return
        }
        val chosen = File(dialog.directory, name)
        if (isBundled(chosen)) {
            JOptionPane.showMessageDialog(frame, "Discs can't be saved inside the app. Choose another folder.", "Save Disc", JOptionPane.ERROR_MESSAGE)
            screen.requestFocusInWindow()
            return
        }
        emulator.saveDiscAs(drive, chosen) { error ->
            SwingUtilities.invokeLater {
                if (error != null) {
                    JOptionPane.showMessageDialog(frame, "Couldn't save ${chosen.name}:\n${error.message ?: error}", "Save Disc", JOptionPane.ERROR_MESSAGE)
                } else {
                    discNames[drive] = chosen.name
                    updateTitle()
                }
            }
        }
        screen.requestFocusInWindow()
    }

    /** Writes the cassette, with anything recorded on it, to a UEF file. */
    private fun saveTape() {
        val dialog = FileDialog(frame, "Save Tape As", FileDialog.SAVE)
        dialog.directory = saveDirectory(defaultTapeDirectory()).path
        dialog.file = tapeName?.takeIf { it.endsWith(".uef") } ?: "tape.uef"
        dialog.isVisible = true
        val name = dialog.file
        if (name == null) {
            screen.requestFocusInWindow()
            return
        }
        val file = File(dialog.directory, if (name.endsWith(".uef")) name else "$name.uef")
        emulator.exportTape { image ->
            SwingUtilities.invokeLater {
                if (image == null) {
                    JOptionPane.showMessageDialog(frame, "There is no tape in the recorder.", "Save Tape", JOptionPane.WARNING_MESSAGE)
                    return@invokeLater
                }
                try {
                    TapeFile.save(image, file)
                    tapeName = file.name
                    updateTitle()
                } catch (e: IOException) {
                    JOptionPane.showMessageDialog(frame, "Couldn't save ${file.name}:\n${e.message ?: e}", "Save Tape", JOptionPane.ERROR_MESSAGE)
                }
            }
        }
        screen.requestFocusInWindow()
    }

    private fun pasteClipboard() {
        val text = try {
            Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String
        } catch (e: Exception) {
            return
        }
        resume()
        val skipped = emulator.type(text)
        if (skipped.isNotEmpty()) {
            JOptionPane.showMessageDialog(
                frame,
                "The BBC keyboard can't type these characters, so they were skipped:\n" +
                    skipped.joinToString(" ") { if (it.isWhitespace()) "U+%04X".format(it.code) else it.toString() },
                "Paste as Typing",
                JOptionPane.WARNING_MESSAGE,
            )
        }
    }

    private fun showKeyboardHelp() {
        JOptionPane.showMessageDialog(
            frame,
            """
            Keys > Keyboard Layout chooses how keys map. [NATURAL] in the title bar shows it.
            Natural types the character your own keyboard produces; letters still follow
            CAPS LOCK, and the key you pressed last replaces any key still held down.
            Physical, the default, is for games and keeps the BBC's symbols:
              Shift+2 = "   Shift+3 = #   Shift+6 = &   Shift+7 = '   Shift+- = =
              ' is :   = is ^   ` is _ (Shift: £)   \ is @

            BBC key          Host key
            f0-f9            F10, F1-F9   (on a Mac, hold fn if they work the screen or sound)
            BREAK            F12   (Keys menu: CTRL+BREAK, SHIFT+BREAK)
            COPY             End
            CAPS LOCK        Caps Lock, or Option/Alt in the Physical layout
            DELETE           Backspace or Delete
            ESCAPE           Esc
            Cursor keys      Arrows
            \ and |          Keys menu, or the key next to the left Shift on ISO keyboards
            SHIFT LOCK       Keys menu

            The title bar shows [CAPS] and [SHIFT LOCK] while their lights are on.
            Paste as Typing types text from the clipboard; lower case turns CAPS LOCK off.

            Tapes: insert one from the Tape menu, then type *TAPE, RETURN, CHAIN "" and RETURN.
            Insert Tape also takes BASIC (.bas) and assembler (.asm) sources, and builds them.
            To save, use Tape > New Blank Tape, SAVE "NAME", then Tape > Save Tape As.
            Tape > Fast Loading skips the wait; [MOTOR] shows the motor is running.

            Machine > Restart As switches to another model: Model A, B, B+64, B+128 or
            Master 128. The tape and discs stay in; the Master keeps its CMOS RAM.

            Discs: insert one from the Disc menu, then SHIFT+BREAK to boot it, or *CAT.
            Changes are saved back to the image file; [DISC] shows the drives are running.
            A double-sided disc's second side is drive 2 (or 3) to DFS.
            """.trimIndent(),
            "Keyboard",
            JOptionPane.PLAIN_MESSAGE,
        )
    }

    private companion object {
        const val BLANK_TAPE = "blank tape"
        const val TAPE_NOTE = "tape.name"
        fun discNote(drive: Int) = "disc$drive.name"
    }
}
