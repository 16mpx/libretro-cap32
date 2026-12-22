package dev.cpchobby.emulator

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView

/** Colours and small pieces shared by all screens, after Zedex's look. */
object Ui {
    const val TEXT = 0xffededf2.toInt()
    const val MUTED = 0xff9a9aa5.toInt()
    const val SECTION = 0xff8b8b99.toInt()
    const val BACKING = 0xff14151a.toInt()
    const val SHEET = 0xff17171d.toInt()
    const val SCRIM = 0x99000000.toInt()
    const val RULE = 0x1affffff
    const val DIVIDER = 0x33ffffff
    const val FIELD = 0x14ffffff
    const val ACTIVE = 0xff00b0c8.toInt()
    const val ACTIVE_BACKING = 0x3300b0c8

    fun icon(context: Context, id: Int, colour: Int = TEXT): Drawable? =
        context.getDrawable(id)?.mutate()?.apply { setTint(colour) }

    fun ripple(view: View, borderless: Boolean = false) {
        val value = TypedValue()
        view.context.theme.resolveAttribute(if (borderless) android.R.attr.selectableItemBackgroundBorderless
            else android.R.attr.selectableItemBackground, value, true)
        view.setBackgroundResource(value.resourceId)
    }

    fun iconButton(context: Context, id: Int, name: String, colour: Int = TEXT, action: () -> Unit) =
        ImageButton(context).apply {
            setImageDrawable(icon(context, id, colour))
            contentDescription = name
            tooltipText = name
            ripple(this, true)
            setOnClickListener { action() }
        }

    /** A bar across the top of a full screen: a way back and a title. */
    fun titleBar(context: Context, title: String, back: () -> Unit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(iconButton(context, R.drawable.ic_chevron_left, context.getString(R.string.back), action = back),
            LinearLayout.LayoutParams(dp(56), dp(56)))
        addView(TextView(context).apply {
            text = title
            textSize = 20f
            setTextColor(TEXT)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }
}

fun View.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

/** A screen laid over the machine, which waits while it is there. */
interface Overlay {
    /** Goes one step back inside the screen, or says there is none. */
    fun back(): Boolean = false
}
