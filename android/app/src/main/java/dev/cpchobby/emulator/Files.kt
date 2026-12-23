package dev.cpchobby.emulator

/** What the emulator can open, by file name. */
object Files {
    private val floppy = setOf("dsk")
    private val tape = setOf("cdt", "tzx")
    private val snapshot = setOf("sna")
    private val cartridge = setOf("cpr")
    private val archive = setOf("zip", "7z")

    fun extension(name: String) = name.substringAfterLast('.', "").lowercase()
    fun stem(name: String) = name.substringAfterLast('/').substringBeforeLast('.')

    fun isFloppy(name: String) = extension(name) in floppy
    fun isTape(name: String) = extension(name) in tape
    fun isSnapshot(name: String) = extension(name) in snapshot
    fun isCartridge(name: String) = extension(name) in cartridge
    fun isArchive(name: String) = extension(name) in archive
    fun isPlaylist(name: String) = extension(name) == "m3u"
    fun isGame(name: String) = isFloppy(name) || isTape(name) || isSnapshot(name) || isCartridge(name) || isPlaylist(name)

    /** Sorts "Disk 2" before "Disk 10". */
    val naturally = Comparator<String> { a, b ->
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                val x = a.substring(i).takeWhile { it.isDigit() }
                val y = b.substring(j).takeWhile { it.isDigit() }
                val order = compareValuesBy(x.trimStart('0'), y.trimStart('0'), { it.length }, { it })
                if (order != 0) return@Comparator order
                i += x.length
                j += y.length
            } else {
                val order = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (order != 0) return@Comparator order
                i++
                j++
            }
        }
        (a.length - i) - (b.length - j)
    }

    /** Finds which files are the disks of one game: "Game (Disk 1).dsk", "game_b.dsk", "game2.dsk"... */
    object Sets {
        private val spelled = Regex("(?<![a-z])(disk|disc|dsk|side|part|tape)[\\s_.-]*([0-9]{1,2}|[a-h])(?![a-z0-9])([\\s_]*of[\\s_]*[0-9]+)?")
        private val short = Regex("(?<![a-z])[ds][0-9]{1,2}(?![a-z0-9])")
        private val ending = Regex("([0-9]{1,2}[a-h]?|(?<=[\\s_.(-])[a-h])[)\\]]?$")
        private val other = Regex("[^a-z0-9#]")

        private fun key(name: String): String? {
            val stem = stem(name).lowercase()
            var marked = short.replace(spelled.replace(stem, "#"), "#")
            if ('#' !in marked) marked = ending.replace(marked, "#")
            return if ('#' in marked) other.replace(marked, "") else null
        }

        /** The members of [names] that belong with [chosen], in order, always including it. */
        fun of(chosen: String, names: List<String>): List<String> {
            val key = key(chosen) ?: return listOf(chosen)
            return (names.filter { key(it) == key } + chosen).distinct().sortedWith(naturally)
        }
    }
}
