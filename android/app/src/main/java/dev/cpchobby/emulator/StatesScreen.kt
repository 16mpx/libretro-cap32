package dev.cpchobby.emulator

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/** The saved states of one game on one machine, each with a picture of its screen. */
class States(root: File, machine: Machine, content: File?) {
    private val base = File(File(root, "states/${machine.name}"),
        content?.let { "${it.parentFile?.name}_${it.name}" } ?: "basic")
    private val quick = File(base, "quick.state")

    val hasQuick get() = quick.exists()
    fun all(): List<File> = base.listFiles().orEmpty().filter { it.extension == "state" }.sortedByDescending { it.lastModified() }

    fun picture(state: File) = File(state.path.removeSuffix(".state") + ".png")
    fun save(isQuick: Boolean): Boolean {
        base.mkdirs()
        val file = if (isQuick) quick else File(base, "${System.currentTimeMillis()}.state")
        if (!Host.saveState(file.path)) return false
        screenshot()?.let { shot -> picture(file).outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        return true
    }
    fun loadQuick() = hasQuick && Host.loadState(quick.path)
    fun isQuick(state: File) = state == quick
    fun delete(state: File) { state.delete(); picture(state).delete() }

    companion object {
        /** The core's pixels are half as wide as they are high, so its lines are doubled for the right shape. */
        fun screenshot(): Bitmap? = Host.picture()?.let { p ->
            val picture = Bitmap.createBitmap(p, 2, p[0], p[0], p[1], Bitmap.Config.ARGB_8888)
            Bitmap.createScaledBitmap(picture, p[0], p[1] * 2, false)
        }
    }
}

@SuppressLint("ViewConstructor")
class StatesScreen(private val activity: Activity, private val states: States, onClose: () -> Unit,
                   private val onLoad: (File) -> Unit) : LinearLayout(activity), Overlay {
    private val scroll = ScrollView(activity)

    init {
        orientation = VERTICAL
        setBackgroundColor(Ui.BACKING)
        isClickable = true
        addView(Ui.titleBar(activity, activity.getString(R.string.load_state), onClose))
        addView(scroll, LayoutParams(MATCH_PARENT, 0, 1f))
        build()
    }

    private fun build() {
        scroll.removeAllViews()
        val columns = maxOf(2, resources.configuration.screenWidthDp / 230)
        val grid = GridLayout(activity).apply { columnCount = columns; setPadding(dp(8), dp(8), dp(8), dp(24)) }
        val width = (resources.displayMetrics.widthPixels - dp(16)) / columns - dp(16)
        for (state in states.all()) grid.addView(card(state, width), GridLayout.LayoutParams().apply {
            this.width = width
            setMargins(dp(8), dp(8), dp(8), dp(8))
        })
        scroll.addView(if (grid.childCount > 0) grid else TextView(activity).apply {
            setText(R.string.no_states)
            textSize = 16f
            setTextColor(Ui.MUTED)
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(48), dp(32), 0)
        })
    }

    private fun card(state: File, width: Int) = LinearLayout(activity).apply {
        orientation = VERTICAL
        setBackgroundColor(Ui.FIELD)
        addView(ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xff000000.toInt())
            BitmapFactory.decodeFile(states.picture(state).path)?.let { setImageBitmap(it) }
            contentDescription = activity.getString(R.string.load_state)
            setOnClickListener { onLoad(state) }
        }, LayoutParams(MATCH_PARENT, width * 7 / 10))
        addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(activity).apply {
                val time = DateUtils.formatDateTime(activity, state.lastModified(),
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)
                text = if (states.isQuick(state)) "${activity.getString(R.string.quick)} · $time" else time
                setTextColor(Ui.TEXT)
                textSize = 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(12), 0, 0, 0)
            }, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(Ui.iconButton(activity, R.drawable.ic_trash, activity.getString(R.string.delete), Ui.SECTION) {
                AlertDialog.Builder(activity).setMessage(R.string.delete_state_question)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.delete) { _, _ -> states.delete(state); build() }.show()
            }, LayoutParams(dp(44), dp(44)))
        })
    }
}
