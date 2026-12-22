package dev.cpchobby.emulator

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** A row the app adds to the core's own settings, in place of the option [key] or on top of a tab. */
class ExtraSetting(val key: String?, val tab: SettingsScreen.Tab, val title: String, val summary: () -> String,
                   val open: () -> Unit)

/** All settings of the machine, on tabs. */
@SuppressLint("ViewConstructor")
class SettingsScreen(private val activity: Activity, private val machine: Machine,
                     private val extras: List<ExtraSetting>, onClose: () -> Unit) : LinearLayout(activity), Overlay {

    /** [groups] are the names of the core's option categories shown on the tab. */
    enum class Tab(val title: Int, val icon: Int, val groups: List<String>) {
        SYSTEM(R.string.tab_system, R.drawable.ic_chip, listOf("System", "Advanced")),
        DISPLAY(R.string.tab_display, R.drawable.ic_display, listOf("Video")),
        CONTROLS(R.string.tab_controls, R.drawable.ic_controls, listOf("Controls")),
    }

    private var tab = Tab.SYSTEM
    private val tabs = LinearLayout(activity)
    private val items = LinearLayout(activity).apply { orientation = VERTICAL; setPadding(0, dp(8), 0, dp(32)) }
    private val scroll = ScrollView(activity).apply { addView(items) }

    init {
        orientation = VERTICAL
        setBackgroundColor(Ui.BACKING)
        isClickable = true
        addView(Ui.titleBar(activity, activity.getString(R.string.settings), onClose))
        for (t in Tab.entries) tabs.addView(TextView(activity).apply {
            tag = t
            setText(t.title)
            textSize = 12f
            gravity = Gravity.CENTER
            compoundDrawablePadding = dp(4)
            setPadding(dp(8), dp(10), dp(8), dp(10))
            setOnClickListener { tab = t; build(); scroll.scrollTo(0, 0) }
        }, LayoutParams(0, WRAP_CONTENT, 1f))
        addView(HorizontalScrollView(activity).apply { isFillViewport = true; addView(tabs) },
            LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(View(activity).apply { setBackgroundColor(Ui.RULE) }, LayoutParams(MATCH_PARENT, 2))
        addView(scroll, LayoutParams(MATCH_PARENT, 0, 1f))
        build()
    }

    fun refresh() = build()

    private fun build() {
        for (i in 0 until tabs.childCount) (tabs.getChildAt(i) as TextView).run {
            val t = tag as Tab
            val colour = if (t == tab) Ui.ACTIVE else Ui.MUTED
            setTextColor(colour)
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, Ui.icon(activity, t.icon, colour), null, null)
            if (t == tab) setBackgroundColor(Ui.ACTIVE_BACKING) else Ui.ripple(this)
        }
        items.removeAllViews()
        for (extra in extras) if (extra.key == null && extra.tab == tab) addExtra(extra)
        val options = Option.all()
        // A category this app does not know about still has to be reachable
        val known = Tab.entries.flatMap { it.groups }
        val groups = tab.groups + if (tab == Tab.SYSTEM) options.map { it.category }.distinct() - known.toSet() else emptyList()
        for (group in groups) {
            val members = options.filter { it.category == group }
            if (members.isEmpty()) continue
            if (group != tab.groups[0]) header(group)
            for (option in members) {
                val extra = extras.find { it.key == option.key }
                if (extra != null) addExtra(extra) else addOption(option)
            }
        }
        if (tab == Tab.SYSTEM) {
            header(activity.getString(R.string.all_settings))
            row(activity.getString(R.string.restore_defaults), activity.getString(R.string.restore_detail)) {
                AlertDialog.Builder(activity).setMessage(R.string.restore_question)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.restore) { _, _ -> Option.resetAll(activity, machine); later() }.show()
            }
        }
    }

    /** A change reaches the core with its next frame, and other options may appear or go with it. */
    private fun later() { postDelayed({ if (isAttachedToWindow) build() }, 150) }

    private fun header(title: String) {
        items.addView(View(activity).apply { setBackgroundColor(Ui.RULE) },
            LayoutParams(MATCH_PARENT, 2).apply { topMargin = dp(8) })
        items.addView(TextView(activity).apply {
            text = title
            textSize = 14f
            setTextColor(Ui.ACTIVE)
            setPadding(dp(72), dp(16), dp(24), dp(4))
        })
    }

    private fun addExtra(extra: ExtraSetting) { row(extra.title, extra.summary()) { extra.open() } }

    private fun addOption(option: Option) {
        fun set(value: String) { Option.set(activity, machine, option.key, value); later() }
        if (option.isSwitch) {
            val on = option.current == "enabled"
            val notes = listOfNotNull(option.info.ifEmpty { null },
                if (option.key == "cap32_scr_crop") activity.getString(R.string.crop_note) else null,
                if (Option.needsRestart(option.key)) activity.getString(R.string.needs_restart) else null)
            row(option.title, notes.joinToString(" ").ifEmpty { null }, on) { set(if (on) "disabled" else "enabled") }
        } else row(option.title, option.currentLabel) {
            AlertDialog.Builder(activity).setCustomTitle(TextView(activity).apply {
                text = listOf(option.title, option.info).filter { it.isNotEmpty() }.joinToString("\n\n")
                setTextColor(Ui.TEXT)
                textSize = 16f
                setPadding(dp(24), dp(20), dp(24), dp(12))
            }).setSingleChoiceItems(option.values.map { it.second }.toTypedArray(),
                option.values.indexOfFirst { it.first == option.current }) { dialog, i ->
                set(option.values[i].first)
                dialog.dismiss()
            }.setNegativeButton(R.string.cancel, null).show()
        }
    }

    private fun row(title: String, summary: String?, checked: Boolean? = null, action: () -> Unit) {
        val words = LinearLayout(activity).apply {
            orientation = VERTICAL
            addView(TextView(activity).apply { text = title; textSize = 16f; setTextColor(Ui.TEXT) })
            if (!summary.isNullOrEmpty()) addView(TextView(activity).apply {
                text = summary
                textSize = 14f
                setTextColor(Ui.MUTED)
            })
        }
        items.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(72), dp(10), dp(32), dp(10))
            Ui.ripple(this)
            setOnClickListener { action() }
            addView(words, LayoutParams(0, WRAP_CONTENT, 1f))
            if (checked != null) addView(FrameLayout(activity).apply {
                addView(Switch(activity).apply { isChecked = checked; isClickable = false; isFocusable = false })
                setPadding(dp(16), 0, 0, 0)
            })
        })
    }
}
