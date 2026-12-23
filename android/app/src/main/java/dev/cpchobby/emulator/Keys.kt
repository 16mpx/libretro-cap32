package dev.cpchobby.emulator

import android.view.KeyEvent

/** libretro key codes (RETROK_*), and the Android keys that produce them. */
object Keys {
    const val BACKSPACE = 8
    const val TAB = 9
    const val RETURN = 13
    const val ESCAPE = 27
    const val SPACE = 32
    const val DELETE = 127
    const val UP = 273
    const val DOWN = 274
    const val RIGHT = 275
    const val LEFT = 276
    const val INSERT = 277
    const val HOME = 278
    const val END = 279
    const val PAGE_UP = 280
    const val PAGE_DOWN = 281
    const val PAD_0 = 256  // the CPC's function keys f0 to f9
    const val PAD_POINT = 266
    const val PAD_ENTER = 271
    const val CAPS_LOCK = 301
    const val RIGHT_SHIFT = 303
    const val LEFT_SHIFT = 304
    const val LEFT_CTRL = 306
    const val LEFT_ALT = 308  // COPY

    fun fromAndroid(code: Int): Int = when (code) {
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 'a'.code + code - KeyEvent.KEYCODE_A
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0'.code + code - KeyEvent.KEYCODE_0
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F9 -> PAD_0 + 1 + code - KeyEvent.KEYCODE_F1
        KeyEvent.KEYCODE_F10 -> PAD_0
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> PAD_0 + code - KeyEvent.KEYCODE_NUMPAD_0
        KeyEvent.KEYCODE_NUMPAD_DOT -> PAD_POINT
        KeyEvent.KEYCODE_NUMPAD_ENTER -> PAD_ENTER
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> LEFT_ALT
        KeyEvent.KEYCODE_DEL -> BACKSPACE
        KeyEvent.KEYCODE_FORWARD_DEL -> DELETE
        KeyEvent.KEYCODE_TAB -> TAB
        KeyEvent.KEYCODE_ENTER -> RETURN
        KeyEvent.KEYCODE_ESCAPE -> ESCAPE
        KeyEvent.KEYCODE_SPACE -> SPACE
        KeyEvent.KEYCODE_DPAD_UP -> UP
        KeyEvent.KEYCODE_DPAD_DOWN -> DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> RIGHT
        KeyEvent.KEYCODE_INSERT -> INSERT
        KeyEvent.KEYCODE_MOVE_HOME -> HOME
        KeyEvent.KEYCODE_MOVE_END -> END
        KeyEvent.KEYCODE_PAGE_UP -> PAGE_UP
        KeyEvent.KEYCODE_PAGE_DOWN -> PAGE_DOWN
        KeyEvent.KEYCODE_SHIFT_LEFT -> LEFT_SHIFT
        KeyEvent.KEYCODE_SHIFT_RIGHT -> RIGHT_SHIFT
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> LEFT_CTRL
        KeyEvent.KEYCODE_CAPS_LOCK -> CAPS_LOCK
        KeyEvent.KEYCODE_MINUS -> '-'.code
        KeyEvent.KEYCODE_EQUALS -> '='.code
        KeyEvent.KEYCODE_LEFT_BRACKET -> '['.code
        KeyEvent.KEYCODE_RIGHT_BRACKET -> ']'.code
        KeyEvent.KEYCODE_BACKSLASH -> '\\'.code
        KeyEvent.KEYCODE_SEMICOLON -> ';'.code
        KeyEvent.KEYCODE_APOSTROPHE -> '\''.code
        KeyEvent.KEYCODE_GRAVE -> '`'.code
        KeyEvent.KEYCODE_COMMA -> ','.code
        KeyEvent.KEYCODE_PERIOD -> '.'.code
        KeyEvent.KEYCODE_SLASH -> '/'.code
        else -> 0
    }
}
