package dev.cpchobby.emulator

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

/**
 * Picks a file from the tablet's storage or an SD card. Archives open like folders.
 * [accepts] says which files are shown, by name.
 */
class FileBrowser(private val activity: Activity, title: String, private val accepts: (String) -> Boolean,
                  private val recents: List<Pick>, private val content: Content, private val onPick: (Pick) -> Unit,
                  private val onClose: () -> Unit) : LinearLayout(activity), Overlay {

    private sealed class Place {
        data class Folder(val dir: File) : Place()
        /** [holder] is the folder or archive this one was opened from. */
        data class Packed(val file: File, val label: String, val holder: Place) : Place()
        data object Recent : Place()
    }

    private class Row(val name: String, val icon: Int, val detail: String, val open: () -> Unit)

    private val prefs = activity.getSharedPreferences("browser", Activity.MODE_PRIVATE)
    private val worker = Executors.newSingleThreadExecutor()
    private val volumes = activity.getSystemService(StorageManager::class.java).storageVolumes
        .filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
        .mapNotNull { v -> v.directory?.let { it to v.getDescription(activity) } }

    private var place: Place = Place.Recent
    private var all = emptyList<Row>()
    private var rows = emptyList<Row>()
    private var asked = 0

    private val rail = LinearLayout(activity).apply { orientation = VERTICAL }
    private val tabs = LinkedHashMap<File?, ImageButton>()
    private val path = TextView(activity).apply {
        setTextColor(Ui.MUTED)
        textSize = 14f
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.START
    }
    private val search = EditText(activity).apply {
        hint = activity.getString(R.string.search)
        setHintTextColor(Ui.SECTION)
        setTextColor(Ui.TEXT)
        textSize = 16f
        setSingleLine()
        imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setBackgroundColor(Ui.FIELD)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = filter()
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }
    private val note = TextView(activity).apply {
        setTextColor(Ui.MUTED)
        textSize = 16f
        gravity = Gravity.CENTER
        setPadding(dp(32), dp(32), dp(32), dp(16))
    }
    private val allow = Button(activity).apply {
        setText(R.string.allow_access)
        setOnClickListener { askForAccess() }
    }
    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val line = recycled as? LinearLayout ?: LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setPadding(dp(16), dp(4), dp(16), dp(4))
                addView(ImageView(activity), LayoutParams(dp(24), dp(24)))
                addView(TextView(activity).apply {
                    setTextColor(Ui.TEXT)
                    textSize = 16f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                    setPadding(dp(16), 0, dp(16), 0)
                }, LayoutParams(0, WRAP_CONTENT, 1f))
                addView(TextView(activity).apply { setTextColor(Ui.MUTED); textSize = 13f })
            }
            val row = rows[position]
            (line.getChildAt(0) as ImageView).setImageDrawable(Ui.icon(activity, row.icon, Ui.SECTION))
            (line.getChildAt(1) as TextView).text = row.name
            (line.getChildAt(2) as TextView).text = row.detail
            return line
        }
    }
    private val list = ListView(activity).apply {
        this.adapter = this@FileBrowser.adapter
        divider = null
        setOnItemClickListener { _, _, i, _ -> rows.getOrNull(i)?.open?.invoke() }
    }

    init {
        setBackgroundColor(Ui.BACKING)
        isClickable = true
        addView(rail, LayoutParams(dp(64), MATCH_PARENT))
        addView(View(activity).apply { setBackgroundColor(Ui.DIVIDER) }, LayoutParams(2, MATCH_PARENT))
        addView(LinearLayout(activity).apply {
            orientation = VERTICAL
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(6), dp(4), dp(2))
                addView(Ui.iconButton(activity, R.drawable.ic_chevron_left, activity.getString(R.string.back)) {
                    if (!back()) onClose()
                }, LayoutParams(dp(48), dp(48)))
                addView(LinearLayout(activity).apply {
                    orientation = VERTICAL
                    addView(TextView(activity).apply { text = title; textSize = 18f; setTextColor(Ui.TEXT) })
                    addView(path)
                }, LayoutParams(0, WRAP_CONTENT, 3f))
                addView(search, LayoutParams(0, WRAP_CONTENT, 2f).apply { marginStart = dp(8) })
                addView(Ui.iconButton(activity, R.drawable.ic_close, activity.getString(R.string.close)) { onClose() },
                    LayoutParams(dp(48), dp(48)))
            })
            addView(FrameLayout(activity).apply {
                addView(list)
                addView(LinearLayout(activity).apply {
                    orientation = VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(note)
                    addView(allow, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                })
            }, LayoutParams(MATCH_PARENT, 0, 1f))
        }, LayoutParams(0, MATCH_PARENT, 1f))

        for ((dir, name) in volumes) {
            val primary = dir == Environment.getExternalStorageDirectory()
            tab(dir, if (primary) R.drawable.ic_folder else R.drawable.ic_card, name) { go(Place.Folder(dir)) }
        }
        if (recents.isNotEmpty()) tab(null, R.drawable.ic_history, activity.getString(R.string.recent)) { go(Place.Recent) }
        val last = prefs.getString(LAST, null)?.let { File(it) }
        val download = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        go(Place.Folder(listOfNotNull(last, download).find { it.isDirectory && it.canRead() }
            ?: Environment.getExternalStorageDirectory()))
    }

    private fun tab(root: File?, icon: Int, name: String, action: () -> Unit) {
        val button = Ui.iconButton(activity, icon, name, action = action)
        tabs[root] = button
        rail.addView(button, LayoutParams(dp(64), dp(64)))
    }

    /** Call when the app comes back to the front: access may have been allowed meanwhile. */
    fun refresh() = go(place, false)

    override fun back(): Boolean {
        when (val p = place) {
            is Place.Packed -> go(p.holder)
            is Place.Folder -> {
                val parent = p.dir.parentFile
                if (volumes.any { it.first == p.dir } || parent == null || !parent.canRead()) return false
                go(Place.Folder(parent))
            }
            Place.Recent -> return false
        }
        return true
    }

    private fun go(to: Place, clear: Boolean = true) {
        place = to
        if (clear) search.text.clear()
        path.text = describe(to)
        val root = when (to) {
            Place.Recent -> null
            else -> volumes.map { it.first }.find { folderOf(to)?.startsWith(it) == true }
        }
        for ((key, button) in tabs) {
            val on = key == root
            button.setImageDrawable(Ui.icon(activity, when {
                key == null -> R.drawable.ic_history
                key == Environment.getExternalStorageDirectory() -> R.drawable.ic_folder
                else -> R.drawable.ic_card
            }, if (on) Ui.ACTIVE else Ui.MUTED))
            if (on) button.setBackgroundColor(Ui.ACTIVE_BACKING) else Ui.ripple(button)
        }
        if (to != Place.Recent && !Environment.isExternalStorageManager()) {
            show(emptyList(), activity.getString(R.string.access_needed), true)
            return
        }
        val request = ++asked
        worker.execute {
            val result = runCatching { read(to) }
            activity.runOnUiThread {
                if (request != asked) return@runOnUiThread
                val found = result.getOrDefault(emptyList())
                show(found, if (result.isFailure) activity.getString(R.string.cannot_open)
                    else activity.getString(R.string.nothing_here), false)
                if (to is Place.Folder) prefs.edit().putString(LAST, to.dir.path).apply()
            }
        }
    }

    private fun show(found: List<Row>, message: String, needsAccess: Boolean) {
        all = found
        note.text = message
        allow.visibility = if (needsAccess) VISIBLE else GONE
        filter()
        list.setSelection(0)
    }

    private fun filter() {
        val wanted = search.text.trim()
        rows = if (wanted.isEmpty()) all else all.filter { it.name.contains(wanted, ignoreCase = true) }
        note.visibility = if (rows.isEmpty()) VISIBLE else GONE
        adapter.notifyDataSetChanged()
    }

    private fun folderOf(p: Place): File? = when (p) {
        is Place.Folder -> p.dir
        is Place.Packed -> folderOf(p.holder)
        Place.Recent -> null
    }

    private fun describe(p: Place): String = when (p) {
        is Place.Folder -> volumes.find { p.dir.startsWith(it.first) }
            ?.let { (root, name) -> (listOf(name) + p.dir.relativeTo(root).path.split('/').filter { it.isNotEmpty() }) }
            ?.joinToString(" › ") ?: p.dir.path
        is Place.Packed -> "${describe(p.holder)} › ${p.label}"
        Place.Recent -> activity.getString(R.string.recent)
    }

    private fun read(p: Place): List<Row> = when (p) {
        is Place.Folder -> {
            val files = p.dir.listFiles().orEmpty().filterNot { it.name.startsWith(".") }
                .sortedWith(compareBy(Files.naturally) { it.name })
            files.filter { it.isDirectory }.map { d ->
                Row(d.name, R.drawable.ic_folder, "") { go(Place.Folder(d)) }
            } + files.filter { it.isFile && (accepts(it.name) || Files.isArchive(it.name)) }.map { f ->
                if (Files.isArchive(f.name)) row(f.name, f.length()) { open(f, f.name, p) }
                else row(f.name, f.length()) { pick(Pick(f)) }
            }
        }
        is Place.Packed -> packed(p.file).map { e ->
            row(e.name, e.size) {
                val chosen = Pick(p.file, e.name)
                if (!Files.isArchive(e.name)) pick(chosen)
                else unpack(chosen, p)
            }
        }
        Place.Recent -> recents.filter { it.file.exists() }.map { r ->
            row(r.name, null, if (r.entry == null) "" else r.file.name) { pick(r) }
        }
    }

    private fun packed(file: File) = Archive(file).entries().filter { accepts(it.name) || Files.isArchive(it.name) }

    /** Looks into an archive. One with a single file in it needs no choosing. */
    private fun open(file: File, label: String, holder: Place) {
        val request = ++asked
        worker.execute {
            val only = runCatching { packed(file) }.getOrNull()?.singleOrNull()?.takeIf { !Files.isArchive(it.name) }
            activity.runOnUiThread {
                if (request != asked) return@runOnUiThread
                if (only != null) pick(Pick(file, only.name)) else go(Place.Packed(file, label, holder))
            }
        }
    }

    private fun unpack(chosen: Pick, holder: Place) {
        val request = ++asked
        worker.execute {
            val file = runCatching { content.nested(chosen) }.getOrNull()
            activity.runOnUiThread {
                if (request != asked) return@runOnUiThread
                if (file != null) open(file, chosen.name, holder)
                else show(emptyList(), activity.getString(R.string.cannot_open), false)
            }
        }
    }

    private fun pick(chosen: Pick) {
        asked++
        onPick(chosen)
    }

    private fun row(name: String, size: Long?, from: String = "", open: () -> Unit): Row {
        val icon = when {
            Files.isArchive(name) -> R.drawable.ic_archive
            Files.isFloppy(name) -> R.drawable.ic_disk
            Files.isTape(name) -> R.drawable.ic_tape
            Files.isCartridge(name) -> R.drawable.ic_card
            Files.isSnapshot(name) -> R.drawable.ic_bookmark
            else -> R.drawable.ic_file
        }
        val kind = Files.extension(name).uppercase()
        val length = size?.takeIf { it >= 0 }?.let { if (it < 1024) "$it B" else "${(it + 512) / 1024} kB" }
        return Row(name, icon, listOfNotNull(from.ifEmpty { null }, kind.ifEmpty { null }, length).joinToString(" · "), open)
    }

    private fun askForAccess() {
        val own = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${activity.packageName}"))
        runCatching { activity.startActivity(own) }
            .recoverCatching { activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        worker.shutdown()
    }

    private companion object {
        const val LAST = "last_folder"
    }
}
