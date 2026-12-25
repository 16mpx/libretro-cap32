package dev.cpchobby.emulator

import java.util.BitSet

/** A byte a cheat writes. [value] is null when the user gives it, [old] is what should be there before, if known. */
class Poke(val address: Int, val value: Int?, val old: Int? = null)

/** How a number is kept in memory, highest byte first. */
enum class Kind(val letter: String) {
    BINARY("n"), BCD("b"), DIGITS("d"), ASCII("a"), HEX("x"), SAME("s");

    /** The bytes of a number the user typed, or null when it does not fit. */
    fun bytes(text: String, size: Int): List<Int>? {
        val typed = text.trim()
        return when (this) {
            BINARY -> number(typed)?.takeIf { size >= 8 || it < 1L shl 8 * size }
                ?.let { n -> List(size) { (n shr 8 * (size - 1 - it) and 0xff).toInt() } }
            SAME -> number(typed)?.takeIf { it < 256 }?.let { n -> List(size) { n.toInt() } }
            HEX -> pairs(typed.removePrefix("&"), size, 16)
            BCD -> if (typed.all { it in '0'..'9' }) pairs(typed, size, 16) else null
            DIGITS -> digits(typed, size)
            ASCII -> digits(typed, size)?.map { it + '0'.code }
        }
    }

    /** The number these bytes stand for, or null when they are not one. */
    fun text(bytes: List<Int>): String? = when (this) {
        BINARY -> bytes.fold(0L) { n, b -> n shl 8 or b.toLong() }.toString()
        SAME -> bytes[0].toString()
        HEX -> "&" + bytes.joinToString("") { "%02X".format(it) }
        BCD -> bytes.joinToString("") { "%02x".format(it) }.takeIf { t -> t.all { it in '0'..'9' } }?.let { short(it) }
        DIGITS -> bytes.takeIf { b -> b.all { it in 0..9 } }?.joinToString("")?.let { short(it) }
        ASCII -> DIGITS.text(bytes.map { it - '0'.code })
    }

    private fun short(digits: String) = digits.trimStart('0').ifEmpty { "0" }

    private fun digits(text: String, size: Int): List<Int>? =
        if (text.isEmpty() || text.length > size || text.any { it !in '0'..'9' }) null
        else text.padStart(size, '0').map { it - '0' }

    private fun pairs(text: String, size: Int, radix: Int): List<Int>? =
        if (text.isEmpty() || text.length > size * 2) null
        else text.padStart(size * 2, '0').chunked(2).map { it.toIntOrNull(radix) ?: return null }

    companion object {
        /** A number as listings write them: decimal, or hexadecimal after &, # or 0x. */
        fun number(text: String): Long? {
            val t = text.trim()
            val hex = listOf("&", "#", "0x", "0X").find { t.startsWith(it) }
            val digits = t.removePrefix(hex ?: "")
            if (digits.isEmpty() || !digits[0].isLetterOrDigit()) return null
            return digits.toLongOrNull(if (hex != null) 16 else 10)
        }
    }
}

/** [kind] is only there for cheats that ask for a number, [hint] says which numbers make sense. */
class Cheat(val name: String, val pokes: List<Poke>, val kind: Kind? = null, val hint: String = "",
            /** From another list than the one that knows the game, so perhaps for another version of it. */
            val other: Boolean = false) {
    private val asked get() = pokes.filter { it.value == null }

    /** The bytes to write, given what the user typed; null when that does not fit. */
    fun bytes(typed: String = ""): Map<Int, Int>? {
        val given = if (kind == null) emptyList() else kind.bytes(typed, asked.size) ?: return null
        return pokes.filter { it.value != null }.associate { it.address to it.value!! } +
            asked.map { it.address }.zip(given)
    }

    fun current(memory: ByteArray): String? = kind?.text(asked.map { memory.at(it.address) })

    /** Whether the memory is long enough for it. */
    fun fits(memory: ByteArray) = pokes.all { it.address < memory.size }

    fun isOn(memory: ByteArray) = kind == null && pokes.all { memory.at(it.address) == it.value }

    /** Whether something else is in memory than this cheat was made for. */
    fun isForeign(memory: ByteArray) = !isOn(memory) &&
        pokes.any { it.old != null && memory.at(it.address) != it.old && memory.at(it.address) != it.value }
}

fun ByteArray.at(address: Int) = this[address].toInt() and 0xff

class KnownGame(val name: String, private val address: Int, private val mark: ByteArray) {
    val aliases = ArrayList<String>()
    val cheats = ArrayList<Cheat>()
    val keys by lazy { (aliases + name).map { CheatList.key(it) } }

    /** How many bytes in memory say that this game is there, or 0 when it is not. */
    fun matches(memory: ByteArray): Int =
        if (mark.isNotEmpty() && address + mark.size <= memory.size && mark.indices.all { memory[address + it] == mark[it] })
            mark.size else 0
}

/** The cheats that came with the app. The form of the text is described in tools/build-pokes.py. */
class CheatList(text: Sequence<String>) {
    val games = ArrayList<KnownGame>()

    init {
        var other = false
        var title = emptyList<String>()
        var pokes = ArrayList<Poke>()
        fun finish() {
            if (pokes.isNotEmpty()) games.last().cheats += Cheat(title[1], pokes,
                title.getOrNull(2)?.let { letter -> Kind.entries.first { it.letter == letter } }, title.getOrElse(3) { "" }, other)
            pokes = ArrayList()
        }
        for (line in text) {
            val part = line.split('\t')
            if (part[0] != "P") finish()
            when (part[0]) {
                "G" -> {
                    other = false
                    games += if (part.size > 3) KnownGame(part[1], part[2].toInt(16),
                        part[3].chunked(2).map { it.toInt(16).toByte() }.toByteArray()) else KnownGame(part[1], 0, ByteArray(0))
                }
                "A" -> games.last().aliases += part[1]
                "O" -> other = true
                "T" -> title = part
                "P" -> pokes += Poke(part[1].toInt(16), part[2].toIntOrNull(16), part[3].toIntOrNull(16))
            }
        }
        finish()
    }

    /** The games that are in memory now, the surest first. */
    fun loaded(memory: ByteArray): List<KnownGame> =
        games.map { it to it.matches(memory) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }

    fun search(text: String): List<KnownGame> {
        val key = key(text)
        return if (key.isEmpty()) emptyList() else games.filter { g -> g.keys.any { key in it } }
            .sortedBy { g -> g.keys.minOf { if (it == key) 0 else if (it.startsWith(key)) 1 else 2 } }
    }

    /** Games that a file could be, going by its name without what follows in brackets. */
    fun suggest(file: String): List<KnownGame> {
        val key = key(title(file))
        if (key.length < 3) return emptyList()
        fun near(a: String, b: String) = b.length >= 5 && a.startsWith(b)
        return games.filter { g -> g.keys.any { it == key || near(it, key) || near(key, it) } }
            .sortedBy { g -> if (key in g.keys) 0 else 1 }
    }

    companion object {
        private val roman = mapOf("ii" to "2", "iii" to "3", "iv" to "4", "v" to "5", "vi" to "6")
        private val small = setOf("the", "a", "an", "of", "and")

        fun title(file: String) = file.split('(', '[')[0].replace('_', ' ').trim().ifEmpty { file }

        /** Names are written in many ways: "Barbarian II", "BARBARIAN 2". */
        fun key(name: String): String {
            val words = name.lowercase().replace("'", "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
                .mapIndexed { i, w -> if (i > 0) roman[w] ?: w else w }.toMutableList()
            if (words.size > 1 && words.last() in setOf("1", "i")) words.removeAt(words.lastIndex)
            return words.filter { it !in small || words.size == 1 }.joinToString("")
        }
    }
}

/**
 * Finds the place of a number in memory. At first every place is possible, and each search
 * leaves out those that do not fit what is known about the number now.
 */
class CheatSearch {
    enum class Change { LESS, MORE, SAME }

    private var last: ByteArray? = null
    private var possible = BitSet()

    val started get() = last != null
    val count get() = possible.cardinality()

    fun forget() {
        last = null
        possible = BitSet()
    }

    fun start(memory: ByteArray) {
        last = memory
        possible = BitSet(memory.size).apply { set(0, memory.size) }
    }

    fun keep(memory: ByteArray, value: Int) {
        if (last?.size != memory.size) start(memory)
        filter(memory) { memory.at(it) == value }
    }

    fun keep(memory: ByteArray, change: Change) {
        val before = last?.takeIf { it.size == memory.size } ?: return start(memory)
        filter(memory) {
            val by = memory.at(it) - before.at(it)
            when (change) { Change.LESS -> by < 0; Change.MORE -> by > 0; Change.SAME -> by == 0 }
        }
    }

    fun found(most: Int): List<Int> = possible.stream().limit(most.toLong()).toArray().toList()

    private fun filter(memory: ByteArray, fits: (Int) -> Boolean) {
        var at = possible.nextSetBit(0)
        while (at >= 0) {
            if (!fits(at)) possible.clear(at)
            at = possible.nextSetBit(at + 1)
        }
        last = memory
    }
}
