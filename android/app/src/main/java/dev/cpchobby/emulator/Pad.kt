package dev.cpchobby.emulator

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs

/** Combines the touch joystick with connected controllers. The first controller used plays with it, the second against it. */
object Pad {
    const val FIRE2 = 1 shl 0  // B on libretro's pad
    const val UP = 1 shl 4
    const val DOWN = 1 shl 5
    const val LEFT = 1 shl 6
    const val RIGHT = 1 shl 7
    const val FIRE = 1 shl 8  // A on libretro's pad
    private const val L2 = 1 shl 12
    private const val R2 = 1 shl 13

    private class Player {
        var device = 0  // 0 is none
        var buttons = 0
        var axes = 0
        val sticks = IntArray(4)
        fun release() { buttons = 0; axes = 0; sticks.fill(0) }
    }

    private var touch = 0
    private val players = Array(2) { Player() }

    fun setTouch(mask: Int) { touch = mask; send(0) }

    fun clear() {
        touch = 0
        players.forEachIndexed { i, player -> player.release(); send(i) }
    }

    private fun send(i: Int) = players[i].run {
        Host.setPad(i, (if (i == 0) touch else 0) or buttons or axes, sticks[0], sticks[1], sticks[2], sticks[3])
    }

    /** Whether this is a game controller, and not a keyboard or the tablet itself. */
    fun isController(device: InputDevice?) = device != null && !device.isVirtual &&
        (device.supportsSource(InputDevice.SOURCE_GAMEPAD) || device.supportsSource(InputDevice.SOURCE_JOYSTICK))

    fun connected() = InputDevice.getDeviceIds().map { InputDevice.getDevice(it) }.filter { isController(it) }.map { it!!.name }

    /** Frees the place of a controller that is gone. */
    fun forget(device: Int) = players.forEachIndexed { i, player ->
        if (player.device == device) {
            player.device = 0
            player.release()
            send(i)
        }
    }

    private fun playerOf(device: Int): Int {
        val known = players.indexOfFirst { it.device == device }
        if (known >= 0) return known
        val free = players.indexOfFirst { it.device == 0 }
        if (free < 0) return 1
        players[free].device = device
        return free
    }

    fun onKey(event: KeyEvent): Boolean {
        val bit = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> 8
            KeyEvent.KEYCODE_BUTTON_X -> 9
            KeyEvent.KEYCODE_BUTTON_SELECT -> 2
            KeyEvent.KEYCODE_BUTTON_START -> 3
            KeyEvent.KEYCODE_BUTTON_B -> 0
            KeyEvent.KEYCODE_BUTTON_Y -> 1
            KeyEvent.KEYCODE_BUTTON_L1 -> 10
            KeyEvent.KEYCODE_BUTTON_R1 -> 11
            KeyEvent.KEYCODE_BUTTON_L2 -> 12
            KeyEvent.KEYCODE_BUTTON_R2 -> 13
            KeyEvent.KEYCODE_BUTTON_THUMBL -> 14
            KeyEvent.KEYCODE_BUTTON_THUMBR -> 15
            // A keyboard's arrows are keys of the machine, a controller's are its joystick
            else -> if (!event.isFromSource(InputDevice.SOURCE_GAMEPAD) && !isController(event.device)) -1 else when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> 4
                KeyEvent.KEYCODE_DPAD_DOWN -> 5
                KeyEvent.KEYCODE_DPAD_LEFT -> 6
                KeyEvent.KEYCODE_DPAD_RIGHT -> 7
                KeyEvent.KEYCODE_DPAD_CENTER -> 8
                else -> -1
            }
        }
        if (bit < 0) return false
        val i = playerOf(event.deviceId)
        val player = players[i]
        player.buttons = if (event.action == KeyEvent.ACTION_DOWN) player.buttons or (1 shl bit)
            else player.buttons and (1 shl bit).inv()
        send(i)
        return true
    }

    fun onMotion(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.action != MotionEvent.ACTION_MOVE) return false
        val i = playerOf(event.deviceId)
        val player = players[i]
        // The left stick also works as the joystick
        val x = event.getAxisValue(MotionEvent.AXIS_HAT_X) + event.getAxisValue(MotionEvent.AXIS_X)
        val y = event.getAxisValue(MotionEvent.AXIS_HAT_Y) + event.getAxisValue(MotionEvent.AXIS_Y)
        fun pulled(a: Int, b: Int) = maxOf(event.getAxisValue(a), event.getAxisValue(b)) > 0.5f
        player.axes = (if (x < -0.5f) LEFT else if (x > 0.5f) RIGHT else 0) or
            (if (y < -0.5f) UP else if (y > 0.5f) DOWN else 0) or
            // Some controllers report their triggers only as axes
            (if (pulled(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE)) L2 else 0) or
            (if (pulled(MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS)) R2 else 0)
        intArrayOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ)
            .forEachIndexed { n, axis ->
                val v = event.getAxisValue(axis)
                player.sticks[n] = if (abs(v) < 0.15f) 0 else (v.coerceIn(-1f, 1f) * 32767).toInt()
            }
        send(i)
        return true
    }
}
