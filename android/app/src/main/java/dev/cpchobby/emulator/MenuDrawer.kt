package dev.cpchobby.emulator

import android.content.Context
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

typealias Page = MenuDrawer.() -> Unit

/** The sheet that slides in from the right. Its pages are built anew each time they are shown. */
class MenuDrawer(context: Context) : FrameLayout(context) {
    var isOpen = false
        private set
    var onChanged: () -> Unit = {}

    private class Step(val title: String, val page: Page, val dim: Boolean)

    private val unit = dp(8)
    private val trail = ArrayList<Step>()
    private val items = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, unit * 2, 0, unit * 2)
    }
    private val sheet = ScrollView(context).apply {
        setBackgroundColor(Ui.SHEET)
        isClickable = true
        addView(items, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
    private val scrim = View(context).apply {
        setBackgroundColor(Ui.SCRIM)
        setOnClickListener { close() }
    }

    init {
        visibility = GONE
        addView(scrim, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(sheet, LayoutParams(dp(320), MATCH_PARENT, Gravity.END))
    }

    /** Opens on a page, or goes on to it when already open. Without [dim] the machine stays clear to see beside it. */
    fun show(title: String, page: Page, dim: Boolean = true) {
        trail += Step(title, page, dim)
        if (isOpen) return build(1)
        isOpen = true
        visibility = VISIBLE
        build(0)
        scrim.alpha = 0f
        scrim.animate().alpha(1f).duration = SLIDE_MS
        sheet.animate().cancel()
        sheet.alpha = 0f
        post {
            sheet.translationX = sheet.width.toFloat()
            sheet.alpha = 1f
            sheet.animate().translationX(0f).setDuration(SLIDE_MS).withEndAction(null)
        }
        onChanged()
    }

    fun refresh() { if (isOpen) build(0) }

    fun back(): Boolean {
        if (!isOpen) return false
        if (trail.size <= 1) close()
        else {
            trail.removeAt(trail.lastIndex)
            build(-1)
        }
        return true
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        hideTyping()
        trail.clear()
        scrim.animate().alpha(0f).duration = SLIDE_MS
        sheet.animate().translationX(sheet.width.toFloat()).setDuration(SLIDE_MS)
            .withEndAction { if (!isOpen) visibility = GONE }
        onChanged()
    }

    private fun build(direction: Int) {
        val focused = findFocus() != null || direction == 0
        if (findFocus() is EditText) hideTyping()
        items.removeAllViews()
        val step = trail.last()
        scrim.setBackgroundColor(if (step.dim) Ui.SCRIM else 0)
        if (trail.size > 1) row(context.getString(R.string.back), R.drawable.ic_chevron_left) { back() }
        if (step.title.isNotEmpty()) section(step.title)
        step.page(this)
        if (direction != 0) {
            sheet.scrollTo(0, 0)
            items.translationX = direction * dp(20).toFloat()
            items.alpha = 0f
            items.animate().translationX(0f).alpha(1f).duration = 140
        }
        if (focused && !isInTouchMode) items.requestFocus()
    }

    private fun hideTyping() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        findFocus()?.clearFocus()
    }

    // What a page is made of

    fun section(title: String) = items.addView(TextView(context).apply {
        text = title.uppercase()
        setTextColor(Ui.SECTION)
        textSize = 11f
        letterSpacing = 0.12f
        setPadding(unit * 3, unit * 2, unit * 3, unit / 2)
    })

    fun rule() = items.addView(View(context).apply { setBackgroundColor(Ui.RULE) },
        LinearLayout.LayoutParams(MATCH_PARENT, 2).apply { setMargins(unit * 3, unit, unit * 3, unit) })

    fun note(text: String) = items.addView(TextView(context).apply {
        this.text = text
        setTextColor(Ui.SECTION)
        textSize = 14f
        setPadding(unit * 3, unit, unit * 3, unit * 2)
    })

    /** Does something and closes the menu. */
    fun item(title: String, icon: Int, detail: String? = null, remove: (() -> Unit)? = null, action: () -> Unit) =
        row(title, icon, detail, remove = remove) { close(); action() }

    /** Changes something on this page and stays. */
    fun toggle(title: String, icon: Int, detail: String? = null, action: () -> Unit) =
        row(title, icon, detail) { action(); refresh() }

    /** Leads to another page. */
    fun submenu(title: String, icon: Int, detail: String? = null, page: Page) =
        row(title, icon, detail, leadsOn = true) { show(title.removeSuffix("…"), page) }

    /** Does something and leaves the menu as it is. */
    fun button(title: String, icon: Int, action: () -> Unit) = row(title, icon, action = action)

    /** A line to type in. The keyboard's own button does [done]. With [ready] the keyboard comes up by itself. */
    fun field(hint: String, text: String = "", numeric: Boolean = false, ready: Boolean = false, done: (() -> Unit)? = null) =
        EditText(context).apply {
            this.hint = hint
            contentDescription = hint
            setHintTextColor(Ui.SECTION)
            setTextColor(Ui.TEXT)
            textSize = 16f
            inputType = if (numeric) InputType.TYPE_CLASS_NUMBER
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                if (done != null) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
            setText(text)
            setSelectAllOnFocus(true)
            setBackgroundColor(Ui.FIELD)
            setPadding(unit * 2, unit * 3 / 2, unit * 2, unit * 3 / 2)
            if (done != null) setOnEditorActionListener { _, _, event ->
                // A real Enter key arrives here twice, pressed and released
                if (event == null || event.action == KeyEvent.ACTION_DOWN) done()
                true
            }
            items.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                .apply { setMargins(unit * 3, unit / 2, unit * 3, unit / 2) })
            if (ready) post {
                requestFocus()
                context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0)
            }
        }

    /** One of a set, ticked when it is the current one. With [stay] the page stays open to try another. */
    fun choice(title: String, chosen: Boolean, detail: String? = null, remove: (() -> Unit)? = null, stay: Boolean = false,
               action: () -> Unit) =
        row(title, R.drawable.ic_tick, detail, tint = if (chosen) Ui.ACTIVE else 0, remove = remove) {
            if (!stay) close()
            action()
            if (stay) refresh()
        }

    private fun row(title: String, icon: Int, detail: String? = null, leadsOn: Boolean = false, tint: Int = Ui.TEXT,
                    remove: (() -> Unit)? = null, action: () -> Unit) {
        val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val words = TextView(context).apply {
            text = if (detail == null) title else "$title\n$detail"
            setTextColor(Ui.TEXT)
            textSize = 16f
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(unit * 3, unit * 7 / 4, unit * 2, unit * 7 / 4)
            compoundDrawablePadding = unit * 2
            setCompoundDrawablesRelativeWithIntrinsicBounds(Ui.icon(context, icon, tint), null,
                if (leadsOn) Ui.icon(context, R.drawable.ic_chevron_right, Ui.SECTION) else null, null)
            Ui.ripple(this)
            setOnClickListener { action() }
        }
        line.addView(words, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (remove != null) line.addView(
            Ui.iconButton(context, R.drawable.ic_trash, context.getString(R.string.delete), Ui.SECTION, remove),
            LinearLayout.LayoutParams(unit * 6, unit * 6))
        items.addView(line)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        sheet.layoutParams.width = minOf(dp(320), MeasureSpec.getSize(widthMeasureSpec) * 8 / 10)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private companion object { const val SLIDE_MS = 180L }
}
