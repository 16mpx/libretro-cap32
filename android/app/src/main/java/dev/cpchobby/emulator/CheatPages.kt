package dev.cpchobby.emulator

import android.app.Activity
import android.app.AlertDialog
import android.widget.EditText
import org.json.JSONArray
import org.json.JSONObject

/** The menu pages for cheats: those that came with the app, the user's own, and finding new ones. */
class CheatPages(private val activity: Activity, private val drawer: MenuDrawer, private val toast: (String) -> Unit,
                 private val gameName: () -> String?) {
    /** A cheat the user typed in or found, for the game with the file name [game]. */
    private class Own(val game: String, val name: String, val address: Int, val value: Int, val hold: Boolean) {
        val numbers get() = "${address(address)}, $value"
        val bytes get() = mapOf(address to value)
    }

    private val list: CheatList by lazy {
        // The file is missing in builds from the bare repository, see tools/build-pokes.py
        runCatching { activity.assets.open("pokes.txt").bufferedReader().useLines { CheatList(it) } }
            .getOrElse { CheatList(emptySequence()) }
    }
    private val saved = activity.getSharedPreferences("pokes", Activity.MODE_PRIVATE)

    /** For another state or a reset: what is kept in place now would only do harm. */
    fun release() {
        held.clear()
        search.forget()
        Host.hold(IntArray(0))
    }

    val page: Page = page@{
        val memory = Host.memory() ?: return@page note(text(R.string.pokes_no_answer))
        if (held.isNotEmpty()) {
            section(text(R.string.poke_held))
            for (name in held.keys.toList()) choice(name, true, stay = true) { letGo(name) }
            note(text(R.string.poke_held_note))
        }
        val loaded = list.loaded(memory)
        val near = (loaded.drop(1) + if (loaded.isEmpty()) gameName()?.let { list.suggest(it) }.orEmpty() else emptyList())
            .distinct().take(6)
        if (loaded.isEmpty()) {
            if (near.isNotEmpty()) section(text(R.string.pokes_perhaps))
            for (game in near) game(game)
            if (list.games.isNotEmpty()) note(text(R.string.pokes_unknown))
            if (near.isNotEmpty()) rule()
            tools()
        } else submenu(text(R.string.pokes_more), R.drawable.ic_search) {  // out of the way of a long list
            tools()
            if (near.isNotEmpty()) section(text(R.string.pokes_perhaps))
            for (game in near) game(game)
        }

        val (mine, others) = own().partition { it.game == gameName().orEmpty() }
        if (mine.isNotEmpty()) section(text(R.string.poke_own))
        for (poke in mine) own(poke, memory)
        if (others.isNotEmpty()) submenu(text(R.string.poke_own_others), R.drawable.ic_poke) {
            val now = Host.memory() ?: return@submenu
            for ((game, pokes) in own().filter { it.game != gameName().orEmpty() }.groupBy { it.game }) {
                section(game.ifEmpty { "BASIC" })
                for (poke in pokes) own(poke, now)
            }
        }
        loaded.firstOrNull()?.let { cheats(it, memory) }
    }

    private fun MenuDrawer.tools() {
        if (list.games.isNotEmpty()) submenu(text(R.string.poke_search), R.drawable.ic_search, page = searchPage)
        submenu(text(R.string.find), R.drawable.ic_poke, page = findPage)
        submenu(text(R.string.poke_add), R.drawable.ic_plus, page = addPage)
    }

    // The cheats that came with the app

    private fun MenuDrawer.cheats(game: KnownGame, memory: ByteArray) {
        section(text(R.string.pokes_for, game.name))
        val (other, sure) = game.cheats.filter { it.fits(memory) }.partition { it.other }
        if (sure.isEmpty() && other.isEmpty()) note(text(R.string.pokes_empty))
        for (cheat in sure) cheat(cheat, memory)
        if (other.isNotEmpty()) submenu(text(R.string.pokes_other), R.drawable.ic_poke) {
            note(text(R.string.pokes_other_note))
            val now = Host.memory() ?: return@submenu
            for (cheat in other) cheat(cheat, now)
        }
    }

    private fun MenuDrawer.cheat(cheat: Cheat, memory: ByteArray) {
        val foreign = cheat.isForeign(memory)
        when {
            cheat.kind != null -> submenu(cheat.name, R.drawable.ic_poke,
                cheat.current(memory)?.let { text(R.string.poke_now, it) }, page = askPage(cheat))
            foreign -> submenu(cheat.name, R.drawable.ic_info, text(R.string.poke_mismatch)) {
                note(text(R.string.poke_mismatch_note))
                item(text(R.string.poke_anyway), R.drawable.ic_poke) { write(cheat.bytes()!!) }
            }
            else -> choice(cheat.name, cheat.isOn(memory), stay = true) { switch(cheat) }
        }
    }

    private fun MenuDrawer.game(game: KnownGame) = submenu(game.name, R.drawable.ic_poke) {
        val memory = Host.memory() ?: return@submenu note(text(R.string.pokes_no_answer))
        cheats(game, memory)
        note(text(R.string.pokes_searched))
    }

    /** Turns a cheat on, or off again by putting back what was there. */
    private fun switch(cheat: Cheat) {
        val memory = Host.memory() ?: return toast(text(R.string.pokes_no_answer))
        if (!cheat.isOn(memory)) return write(cheat.bytes()!!)
        val before = cheat.pokes.associate { it.address to (originals[it.address] ?: it.old) }
        if (before.values.any { it == null }) return toast(text(R.string.poke_already))
        Host.poke(flat(before.mapValues { it.value!! }))
        originals -= before.keys
    }

    private fun write(bytes: Map<Int, Int>) {
        val memory = Host.memory()?.takeIf { m -> bytes.keys.all { it < m.size } }
        if (memory == null || !Host.poke(flat(bytes))) return toast(text(R.string.pokes_no_answer))
        for ((address, value) in bytes) if (memory.at(address) != value) originals.putIfAbsent(address, memory.at(address))
    }

    private fun askPage(cheat: Cheat): Page = {
        val hex = cheat.kind == Kind.HEX
        lateinit var input: EditText
        fun use(action: (String, Map<Int, Int>) -> Unit) {
            val typed = input.text.toString().trim()
            val bytes = cheat.bytes(typed) ?: return toast(text(R.string.poke_bad_number))
            drawer.close()
            action(typed, bytes)
        }
        val set = { use { typed, bytes ->
            write(bytes)
            toast(text(R.string.poke_done, cheat.name, typed))
        } }
        Host.memory()?.let { cheat.current(it) }?.let { note(text(R.string.poke_now, it)) }
        input = field(if (hex) text(R.string.poke_hex, cheat.hint) else text(R.string.poke_range, cheat.hint), numeric = !hex,
            ready = true, done = set)
        button(text(R.string.poke_set), R.drawable.ic_poke, set)
        button(text(R.string.poke_hold), R.drawable.ic_tick) { use { typed, bytes -> hold("${cheat.name}: $typed", bytes) } }
    }

    private val searchPage: Page = {
        lateinit var input: EditText
        val go = {
            val found = list.search(input.text.toString()).take(RESULTS)
            if (found.isEmpty()) toast(text(R.string.poke_search_none))
            else drawer.show(input.text.toString().trim(), { for (game in found) game(game) })
        }
        input = field(text(R.string.poke_search_hint), gameName()?.let { CheatList.title(it) }.orEmpty(), done = go)
        button(text(R.string.search), R.drawable.ic_search, go)
    }

    // Keeping bytes as they are

    private fun hold(name: String, bytes: Map<Int, Int>) {
        held.entries.removeAll { it.value.keys == bytes.keys }
        held[name] = bytes
        holdAll()
    }

    private fun letGo(name: String) {
        held -= name
        holdAll()
    }

    private fun holdAll() {
        if (!Host.hold(held.values.map { flat(it) }.fold(IntArray(0)) { all, more -> all + more }))
            toast(text(R.string.pokes_no_answer))
    }

    // The user's own

    private fun own(): List<Own> = runCatching {
        val array = JSONArray(saved.getString(OWN, "[]"))
        List(array.length()) { i ->
            array.getJSONObject(i).run {
                Own(getString("game"), getString("name"), getInt("address"), getInt("value"), getBoolean("hold"))
            }
        }
    }.getOrDefault(emptyList())

    private fun store(pokes: List<Own>) {
        val array = JSONArray(pokes.map {
            JSONObject().put("game", it.game).put("name", it.name).put("address", it.address).put("value", it.value).put("hold", it.hold)
        })
        saved.edit().putString(OWN, array.toString()).commit()  // the process may end right after this
    }

    private fun save(name: String, address: Int, value: Int, hold: Boolean) {
        val called = name.trim().ifEmpty { "POKE ${address(address)},$value" }
        store(own() + Own(gameName().orEmpty(), called, address, value, hold))
        toast(text(R.string.poke_saved))
    }

    private fun MenuDrawer.own(poke: Own, memory: ByteArray) {
        val cheat = Cheat(poke.name, listOf(Poke(poke.address, poke.value)))
        if (!cheat.fits(memory)) return
        val title = "${poke.name}: ${poke.value}"
        val delete = {
            AlertDialog.Builder(activity).setMessage(text(R.string.poke_delete_question, poke.name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ ->
                    store(own().filterNot { it.game == poke.game && it.name == poke.name && it.numbers == poke.numbers && it.hold == poke.hold })
                    refresh()
                }.show()
            Unit
        }
        if (poke.hold) choice(poke.name, title in held, text(R.string.poke_kept, poke.numbers), delete, stay = true) {
            if (title in held) letGo(title) else hold(title, poke.bytes)
        } else choice(poke.name, cheat.isOn(memory), poke.numbers, delete, stay = true) { switch(cheat) }
    }

    private val addPage: Page = {
        note(text(R.string.poke_add_note))
        val address = field(text(R.string.poke_address))
        val value = field(text(R.string.poke_value))
        val name = field(text(R.string.poke_name))
        fun use(action: (Int, Int) -> Unit) {
            val where = Kind.number(address.text.toString())?.takeIf { it <= 0xffff }
            val what = Kind.number(value.text.toString())?.takeIf { it <= 0xff }
            if (where == null || what == null) return toast(text(R.string.poke_bad))
            drawer.close()
            action(where.toInt(), what.toInt())
        }
        button(text(R.string.poke_try), R.drawable.ic_poke) { use { a, v ->
            write(mapOf(a to v))
            toast("POKE ${address(a)},$v")
        } }
        button(text(R.string.poke_save), R.drawable.ic_plus) { use { a, v -> save(name.text.toString(), a, v, false) } }
        button(text(R.string.poke_save_hold), R.drawable.ic_plus) { use { a, v -> save(name.text.toString(), a, v, true) } }
    }

    // Finding a cheat. The menu closes after each step, because one has to play on before the next.

    private val findPage: Page = {
        val count = search.count
        note(if (search.started) left(count) else text(R.string.find_note))
        lateinit var input: EditText
        val go = {
            val value = Kind.number(input.text.toString())?.takeIf { it <= 0xff }
            if (value == null) toast(text(R.string.find_number)) else look { search.keep(it, value.toInt()) }
        }
        input = field(text(R.string.find_number), numeric = true, done = go)
        button(text(R.string.search), R.drawable.ic_search, go)
        if (!search.started) {
            item(text(R.string.find_unknown), R.drawable.ic_poke) {
                Host.memory()?.let {
                    search.start(it)
                    toast(text(R.string.find_started))
                } ?: toast(text(R.string.pokes_no_answer))
            }
            note(text(R.string.find_unknown_note))
        } else {
            button(text(R.string.find_less), R.drawable.ic_chevron_left) { look { search.keep(it, CheatSearch.Change.LESS) } }
            button(text(R.string.find_more), R.drawable.ic_chevron_right) { look { search.keep(it, CheatSearch.Change.MORE) } }
            button(text(R.string.find_same), R.drawable.ic_tick) { look { search.keep(it, CheatSearch.Change.SAME) } }
            if (count <= SHOWN) {
                section(text(R.string.find_found))
                val memory = Host.memory()
                for (place in search.found(SHOWN)) submenu(address(place), R.drawable.ic_poke,
                    memory?.let { text(R.string.poke_now, it.at(place).toString()) }, foundPage(place))
            }
            rule()
            button(text(R.string.find_restart), R.drawable.ic_reset) { search.forget(); drawer.refresh() }
        }
    }

    private fun look(step: (ByteArray) -> Unit) {
        step(Host.memory() ?: return toast(text(R.string.pokes_no_answer)))
        val count = search.count
        when {
            count == 0 -> { search.forget(); toast(text(R.string.find_none)); drawer.refresh() }
            count <= SHOWN -> drawer.refresh()
            else -> { drawer.close(); toast(text(R.string.find_play_on, left(count))) }
        }
    }

    private fun left(count: Int) = activity.resources.getQuantityString(R.plurals.find_left, count, count)

    private fun foundPage(place: Int): Page = {
        lateinit var name: EditText
        lateinit var input: EditText
        fun use(action: (Int) -> Unit) {
            val value = Kind.number(input.text.toString())?.takeIf { it <= 0xff } ?: return toast(text(R.string.poke_bad_number))
            drawer.close()
            action(value.toInt())
        }
        input = field(text(R.string.poke_range, "0 – 255"), numeric = true)
        name = field(text(R.string.poke_name))
        fun called(value: Int) = "${name.text.toString().trim().ifEmpty { address(place) }}: $value"
        button(text(R.string.poke_set), R.drawable.ic_poke) { use { write(mapOf(place to it)); toast(called(it)) } }
        button(text(R.string.poke_hold), R.drawable.ic_tick) { use { hold(called(it), mapOf(place to it)) } }
        button(text(R.string.poke_save), R.drawable.ic_plus) { use { save(name.text.toString(), place, it, false) } }
        button(text(R.string.poke_save_hold), R.drawable.ic_plus) { use { save(name.text.toString(), place, it, true) } }
    }

    private fun text(id: Int, vararg values: Any) = activity.getString(id, *values)

    private companion object {
        const val OWN = "own"
        const val RESULTS = 40
        const val SHOWN = 10

        // These belong to the machine, which has this process to itself and outlives the activity's views
        val held = LinkedHashMap<String, Map<Int, Int>>()
        /** What was in memory before a cheat. */
        val originals = HashMap<Int, Int>()
        val search = CheatSearch()

        fun flat(bytes: Map<Int, Int>) = bytes.flatMap { listOf(it.key, it.value) }.toIntArray()
        fun address(at: Int) = "&%04X".format(at)
    }
}
