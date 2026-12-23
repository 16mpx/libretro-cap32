package dev.cpchobby.emulator

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/** The looks of the on-screen keyboard. */
enum class KeyboardLook(val title: Int, val detail: Int) {
    MATCH(R.string.look_match, R.string.look_match_detail),
    COLOURS(R.string.look_464, R.string.look_464_detail),
    GREYS(R.string.look_6128, R.string.look_6128_detail),
    BUILT_IN(R.string.look_built_in, R.string.look_built_in_detail);

    fun create(context: Context, machine: Machine, language: CpcKeys.Language): KeyboardView = when (this) {
        MATCH -> (if (machine == Machine.CPC464) COLOURS else GREYS).create(context, machine, language)
        COLOURS -> DrawnKeyboard(context, language, KeyColours.CPC464)
        GREYS -> DrawnKeyboard(context, language, KeyColours.CPC6128)
        BUILT_IN -> PictureKeyboard(context, language)
    }
}

/**
 * A keyboard below the picture. SHIFT and CONTROL work both ways: hold them while pressing another key, or tap
 * them and they stay down for the next key.
 */
abstract class KeyboardView(context: Context) : View(context) {
    /** The keys as they are placed now. */
    protected abstract val keys: List<CpcKey>
    /** How far beside a key a finger may land. */
    protected abstract val reach: Float

    private val touches = HashMap<Int, CpcKey>()
    private val latched = HashSet<CpcKey>()   // tapped, waiting for the next key
    private var spent = false                 // the latched ones have had their key
    private val used = HashSet<CpcKey>()      // held while another key was pressed
    private val toUnlatch = HashSet<CpcKey>() // tapped a second time

    /** The light of the disk drive. */
    var light = false
        set(value) { if (value != field) { field = value; invalidate() } }

    protected val portrait get() = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    /** Half of a lying screen stays for the picture. */
    protected fun heightFor(natural: Float) =
        if (portrait) natural.toInt() else minOf(natural.toInt(), resources.displayMetrics.heightPixels / 2)

    protected fun pressed(key: CpcKey) = touches.containsValue(key)
    /** Both SHIFT keys are one to the CPC. */
    protected fun lit(key: CpcKey) = key.isModifier && down(key.code)
    protected val shifted get() = down(CpcKeys.SHIFT)
    private fun down(code: Int) = touches.values.any { it.code == code } || latched.any { it.code == code }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val i = event.actionIndex
        val id = event.getPointerId(i)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> keyAt(event.getX(i), event.getY(i))?.let { press(id, it) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> touches.remove(id)?.let { release(it) }
            MotionEvent.ACTION_CANCEL -> releaseAll()
        }
        invalidate()
        return true
    }

    /** The key under the finger, or the nearest one if the finger landed just beside it. */
    private fun keyAt(x: Float, y: Float): CpcKey? {
        fun distance(r: RectF): Float {
            val dx = maxOf(r.left - x, 0f, x - r.right)
            val dy = maxOf(r.top - y, 0f, y - r.bottom)
            return dx * dx + dy * dy
        }
        fun distance(k: CpcKey) = minOf(distance(k.rect), k.lower?.let { distance(it) } ?: Float.MAX_VALUE)
        return keys.minByOrNull { distance(it) }?.takeIf { distance(it) < reach * reach }
    }

    private fun press(id: Int, key: CpcKey) {
        if (pressed(key)) return
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        touches[id] = key
        if (key.isModifier) {
            val before = latched.filter { it.code == key.code }
            if (before.isEmpty()) Host.cpcKey(key.code, true)
            else {
                latched -= before.toSet()
                toUnlatch += key
            }
        } else {
            if (spent) liftLatched()  // the last key is still held, but this one is not for them
            spent = latched.isNotEmpty()
            used += touches.values.filter { it.isModifier }
            Host.cpcKey(key.code, true)
        }
    }

    private fun release(key: CpcKey) {
        if (key.isModifier) {
            val wasUsed = used.remove(key)
            val wasLatched = toUnlatch.remove(key)
            if (wasUsed || wasLatched) lift(key) else latched += key
        } else {
            Host.cpcKey(key.code, false)
            if (touches.values.all { it.isModifier }) liftLatched()
        }
    }

    private fun liftLatched() {
        val waiting = latched.toList()
        latched.clear()
        spent = false
        waiting.forEach { lift(it) }
    }

    /** Lets a modifier go, unless the other key with the same code still holds it. */
    private fun lift(key: CpcKey) { if (!down(key.code)) Host.cpcKey(key.code, false) }

    fun releaseAll() {
        val held = (touches.values + latched).map { it.code }.distinct()
        touches.clear()
        latched.clear()
        spent = false
        used.clear()
        toUnlatch.clear()
        held.forEach { Host.cpcKey(it, false) }
        invalidate()
    }
}
