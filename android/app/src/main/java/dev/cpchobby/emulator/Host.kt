package dev.cpchobby.emulator

import android.view.Surface

/** The native side (host.cpp). One core per process. */
object Host {
    init { System.loadLibrary("host") }

    external fun start(library: String, systemDir: String, saveDir: String, content: String?): Boolean
    external fun stop()
    external fun setPaused(value: Boolean)
    external fun setSurface(surface: Surface?)
    /** Shows the latest picture again, for when the machine is paused. */
    external fun redraw()
    /** [source] is a GLSL file as RetroArch uses them, or null for none. Says whether it works here. */
    external fun setFilter(source: String?, linear: Boolean): Boolean
    external fun key(code: Int, down: Boolean)
    /** Starts the machine again, and the game in it. */
    external fun reset()
    /** Starts the machine again without the game. */
    external fun resetToBasic()
    /** A key of the CPC, with a code from [CpcKeys]. */
    external fun cpcKey(code: Int, down: Boolean)
    /** Whether a controller asked to show or hide the keyboard since the last call. */
    external fun takeKeyboardWish(): Boolean
    /** Writes what a game saved on its disk to the app's files. */
    external fun saveDisk()
    /** [player] is 0 or 1, [buttons] is a bit mask of [Pad] values, the sticks go from -32767 to 32767. */
    external fun setPad(player: Int, buttons: Int, lx: Int, ly: Int, rx: Int, ry: Int)
    external fun setFastForward(value: Boolean)
    external fun isFastForward(): Boolean
    external fun setOption(key: String, value: String)
    external fun options(): Array<String>
    external fun saveState(path: String): Boolean
    external fun loadState(path: String): Boolean
    /** Puts a disk or tape image in the drive while the machine runs. */
    external fun insertImage(path: String): Boolean
    external fun insertedImage(): String?
    external fun eject(): Boolean
    /** A copy of the CPC's memory: its 64 KB, then those of the extra banks. */
    external fun memory(): ByteArray?
    /** Writes into the memory. [bytes] are pairs of an address and a value. */
    external fun poke(bytes: IntArray): Boolean
    /** Writes these before every frame from now on, instead of those of the last call. */
    external fun hold(bytes: IntArray): Boolean
    external fun driveLight(): Boolean
    /** The latest picture as width, height and ARGB pixels. */
    external fun picture(): IntArray?
    external fun takeMessage(): String?
    external fun aspect(): Float
    external fun isRunning(): Boolean
}
