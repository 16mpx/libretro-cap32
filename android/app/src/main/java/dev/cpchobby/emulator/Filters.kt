package dev.cpchobby.emulator

import android.content.Context
import java.io.File

/** The filters that shape the picture: a few from libretro's collection, and files the user adds in the same format. */
class Filters(private val context: Context) {
    /** [linear] is whether the filter wants its pixels blended, as its preset in RetroArch says. */
    private enum class Built(val title: Int, val detail: Int, val file: String?, val linear: Boolean) {
        SHARP(R.string.filter_sharp, R.string.filter_sharp_detail, "sharp-bilinear-simple", true),
        SMOOTH(R.string.filter_smooth, R.string.filter_smooth_detail, null, true),
        TV(R.string.filter_tv, R.string.filter_tv_detail, "zfast_crt", true),
        TV_LINES(R.string.filter_tv_lines, R.string.filter_tv_lines_detail, "crt-easymode", false),
        TV_CURVED(R.string.filter_tv_curved, R.string.filter_tv_curved_detail, "crt-geom", false),
        ROUNDED(R.string.filter_rounded, R.string.filter_rounded_detail, "xbr-lv2", false),
    }

    class Entry(val id: String, val title: String, val detail: String?, val added: Boolean)

    private val settings = context.getSharedPreferences("app", Context.MODE_PRIVATE)
    private val folder = File(context.filesDir, "filters")

    val current get() = settings.getString(KEY, null) ?: Built.SHARP.name

    fun all(): List<Entry> = Built.entries.map { Entry(it.name, context.getString(it.title), context.getString(it.detail), false) } +
        folder.list().orEmpty().sorted().map { Entry(it, Files.stem(it), context.getString(R.string.filter_added), true) }

    fun title() = all().find { it.id == current }?.title ?: context.getString(Built.SHARP.title)

    /** Uses the chosen filter, or the default when that one no longer works. */
    fun apply() { if (!load(current)) load(Built.SHARP.name) }

    fun choose(id: String): Boolean {
        if (!load(id)) return false
        settings.edit().putString(KEY, id).apply()
        Host.redraw()
        return true
    }

    private fun load(id: String): Boolean {
        val built = Built.entries.find { it.name == id }
        val source = runCatching {
            if (built == null) File(folder, id).readText()
            else built.file?.let { context.assets.open("filters/$it.glsl").use { file -> file.readBytes().decodeToString() } }
        }.getOrElse { return false }
        return Host.setFilter(source, built?.linear ?: true)
    }

    /** Keeps a copy of a filter file and returns its id. */
    fun add(name: String, data: ByteArray): String {
        folder.mkdirs()
        File(folder, name).writeBytes(data)
        return name
    }

    fun remove(id: String) {
        if (id == current) choose(Built.SHARP.name)
        File(folder, id).delete()
    }

    private companion object { const val KEY = "filter" }
}
