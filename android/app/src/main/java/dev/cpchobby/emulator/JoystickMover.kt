package dev.cpchobby.emulator

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Lies over the machine while the touch joystick is being moved: a bar with buttons, and drags for the rest. */
@SuppressLint("ViewConstructor")
class JoystickMover(context: Context, private val joystick: JoystickView, onDone: () -> Unit) : FrameLayout(context), Overlay {
    init {
        val bar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.SHEET)
            isClickable = true
            setPadding(dp(16), 0, dp(4), 0)
            addView(TextView(context).apply {
                setText(R.string.move_help)
                textSize = 14f
                setTextColor(Ui.TEXT)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            button("−", R.string.smaller) { joystick.resize(-0.1f) }
            button("+", R.string.larger) { joystick.resize(0.1f) }
            button(context.getString(R.string.move_reset)) { joystick.resetPlaces() }
            button(context.getString(R.string.done), colour = Ui.ACTIVE, action = onDone)
        }
        addView(bar, LayoutParams(MATCH_PARENT, dp(52), Gravity.TOP))
    }

    private fun LinearLayout.button(label: String, name: Int = 0, colour: Int = Ui.TEXT, action: () -> Unit) =
        addView(TextView(context).apply {
            text = label
            if (name != 0) contentDescription = context.getString(name)
            textSize = if (label.length == 1) 24f else 16f
            setTextColor(colour)
            gravity = Gravity.CENTER
            minWidth = dp(52)
            setPadding(dp(12), 0, dp(12), 0)
            Ui.ripple(this)
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))

    override fun onAttachedToWindow() { super.onAttachedToWindow(); joystick.moving = true }
    override fun onDetachedFromWindow() { joystick.moving = false; super.onDetachedFromWindow() }

    /** Takes every touch, so that nothing below is pressed, and lets the joystick follow it. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val here = IntArray(2).also { getLocationInWindow(it) }
        val there = IntArray(2).also { joystick.getLocationInWindow(it) }
        val moved = MotionEvent.obtain(event)
        moved.offsetLocation((here[0] - there[0]).toFloat(), (here[1] - there[1]).toFloat())
        joystick.onTouchEvent(moved)
        moved.recycle()
        return true
    }
}
