package dev.cpchobby.emulator

import android.content.Context
import android.widget.FrameLayout

/** Shows its child, centred or at the top, at the largest size with the machine's aspect ratio. */
class AspectLayout(context: Context) : FrameLayout(context) {
    var aspect = 4f / 3f
        set(value) { if (value != field) { field = value; requestLayout() } }

    var atTop = false
        set(value) { if (value != field) { field = value; requestLayout() } }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val cw = minOf(w, (h * aspect).toInt())
        val ch = minOf(h, (w / aspect).toInt())
        for (i in 0 until childCount) getChildAt(i).measure(
            MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        for (i in 0 until childCount) getChildAt(i).run {
            val x = (right - left - measuredWidth) / 2
            val y = if (atTop) 0 else (bottom - top - measuredHeight) / 2
            layout(x, y, x + measuredWidth, y + measuredHeight)
        }
    }
}
