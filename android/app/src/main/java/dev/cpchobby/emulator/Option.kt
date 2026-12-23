package dev.cpchobby.emulator

import android.content.Context

/** One setting offered by the running core. */
class Option(record: String) {
    private val f = record.split(SEPARATOR, limit = 7)
    val category = f[0]
    val key = f[1]
    val title = f[2]
    val info = f[3]
    val current = f[4]
    val fallback = f[5]
    /** Value and label pairs. */
    val values by lazy { f[6].split(SEPARATOR).chunked(2) { it[0] to it[1] } }
    /** Only on and off; the length spares unpacking long lists. */
    val isSwitch get() = f[6].length < 100 && values.map { it.first }.toSet() == setOf("disabled", "enabled")
    val currentLabel: String get() {
        var at = 0
        val all = f[6]
        while (at < all.length) {
            val middle = all.indexOf(SEPARATOR, at)
            val end = all.indexOf(SEPARATOR, middle + 1).let { if (it < 0) all.length else it }
            if (middle - at == current.length && all.startsWith(current, at)) return all.substring(middle + 1, end)
            at = end + 1
        }
        return current
    }

    companion object {
        private const val SEPARATOR = '\u001f'

        private const val MODEL = "cap32_model"
        const val LANGUAGE = "cap32_lang_layout"
        private const val COLOURS = "cap32_gfx_colors"

        /** Handled by the app itself, or for the core's own keyboard, or, for the light guns, not supported by the app. */
        private fun hidden(key: String) =
            key == MODEL || key == COLOURS || key == "cap32_keyboard_transparency" || "lightgun" in key

        /** The core reads these only when it starts. */
        fun needsRestart(key: String) = key == "cap32_scr_crop"

        fun all() = Host.options().map { Option(it) }.filterNot { hidden(it.key) }

        private fun prefs(context: Context, machine: Machine) =
            context.getSharedPreferences("options_${machine.name}", Context.MODE_PRIVATE)

        /** The language of the machine's keys, also before the core has started. */
        fun language(context: Context, machine: Machine) = prefs(context, machine).getString(LANGUAGE, null)
            .let { chosen -> CpcKeys.Language.entries.find { it.option == chosen } ?: CpcKeys.Language.ENGLISH }

        /** Before the core starts: its model, and with [saved] the settings made for it. */
        fun prepare(context: Context, machine: Machine, saved: Boolean) {
            if (saved) prefs(context, machine).all.forEach { (k, v) -> Host.setOption(k, v.toString()) }
            Host.setOption(MODEL, machine.model)
        }

        fun set(context: Context, machine: Machine, key: String, value: String) {
            prefs(context, machine).edit().putString(key, value).apply()
            Host.setOption(key, value)
        }

        fun resetAll(context: Context, machine: Machine) {
            all().forEach { Host.setOption(it.key, it.fallback) }
            prefs(context, machine).edit().clear().apply()
        }
    }
}
