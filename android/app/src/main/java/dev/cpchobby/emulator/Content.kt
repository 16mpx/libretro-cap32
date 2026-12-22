package dev.cpchobby.emulator

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream

/** A file the user picked: a file on the tablet, or one inside an archive. */
data class Pick(val file: File, val entry: String? = null) {
    val name get() = entry?.substringAfterLast('/') ?: file.name

    fun save() = listOfNotNull(file.path, entry).joinToString("\u001f")

    companion object {
        fun load(text: String) = text.split('\u001f').let { Pick(File(it[0]), it.getOrNull(1)) }
    }
}

/** A game ready to run: [images] are all its disks or tapes, [start] is the one to run, unless a [playlist] says how. */
class Game(val images: List<File>, val start: Int, val playlist: File? = null)

/** Games run from copies inside the app, so that they can save on their disks and the originals stay as they are. */
class Content(private val context: Context) {
    private val root = File(context.filesDir, "content").apply { mkdirs() }

    fun prepare(pick: Pick): Game {
        if (Files.isPlaylist(pick.name)) return playlist(pick)
        val chosen: File
        val images: List<File>
        if (pick.entry != null) {
            val names = Archive(pick.file).entries().map { it.name }
            val group = when {
                Files.isFloppy(pick.name) -> disksWith(pick.entry, names.filter { Files.isFloppy(it) })
                Files.isTape(pick.name) -> disksWith(pick.entry, names.filter { Files.isTape(it) })
                else -> listOf(pick.entry)
            }
            val copies = copyEntries(pick.file, group)
            chosen = copies.getValue(pick.entry)
            images = group.map { copies.getValue(it) }
        } else {
            chosen = pick.file.inputStream().use { copy(pick.name, it) }
            val beside = pick.file.parentFile?.list().orEmpty().toList()
            val group = when {
                Files.isFloppy(pick.name) -> Files.Sets.of(pick.name, beside.filter { Files.isFloppy(it) })
                Files.isTape(pick.name) -> Files.Sets.of(pick.name, beside.filter { Files.isTape(it) })
                else -> listOf(pick.name)
            }.around(pick.name)
            images = group.map { name ->
                if (name == pick.name) chosen
                else File(pick.file.parentFile, name).inputStream().use { copy(name, it) }
            }
        }
        // Games are also spread as one archive per disk
        val others = if (pick.entry != null && images.size == 1 && Files.isFloppy(pick.name)) archivesBeside(pick.file)
            else emptyList()
        val all = (images + others).distinct()
        val ordered = if (others.isEmpty()) all else all.sortedWith(compareBy(Files.naturally) { it.name })
        return Game(ordered, ordered.indexOf(chosen))
    }

    fun bytes(pick: Pick, limit: Int = 1 shl 20): ByteArray {
        fun read(input: InputStream): ByteArray {
            val out = ByteArrayOutputStream()
            val part = ByteArray(8192)
            while (true) {
                val n = input.read(part)
                if (n < 0) return out.toByteArray()
                out.write(part, 0, n)
                if (out.size() > limit) throw IOException("too large")
            }
        }
        if (pick.entry == null) return pick.file.inputStream().use { read(it) }
        var data = ByteArray(0)
        Archive(pick.file).read(listOf(pick.entry)) { _, input -> data = read(input) }
        return data
    }

    /** An archive inside an archive has to be unpacked before it can be looked into. */
    fun nested(pick: Pick): File {
        val folder = File(context.cacheDir, "nested").apply { mkdirs() }
        val name = Integer.toHexString("${pick.file.path}:${pick.file.lastModified()}:${pick.entry}".hashCode())
        val target = File(File(folder, name).apply { mkdirs() }, safe(pick.name))
        if (!target.exists()) Archive(pick.file).read(listOf(pick.entry!!)) { _, data -> write(target, data) }
        return target
    }

    private fun playlist(pick: Pick): Game {
        val lines = String(bytes(pick)).lines()
        val names = lines.map { it.trim().substringBefore('|').replace('\\', '/') }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        val images = if (pick.entry != null) {
            val entries = Archive(pick.file).entries().map { it.name }
            val found = names.mapNotNull { n -> entries.find { it.equals(pick.entry.folder() + n, true) } }
            copyEntries(pick.file, found).let { copies -> found.map { copies.getValue(it) } }
        } else names.map { File(pick.file.parentFile, it) }.filter { it.isFile }
            .map { f -> f.inputStream().use { copy(f.name, it) } }
        if (images.isEmpty()) throw IOException("empty playlist")
        // What to type to start the game. Only the core understands this line, so it gets a playlist of the copies.
        val command = lines.find { it.trim().startsWith(COMMAND) } ?: return Game(images.distinct(), 0)
        val text = (listOf(command.trim()) + images.distinct().map { it.path }).joinToString("\n", postfix = "\n")
        return Game(images.distinct(), 0, copy(pick.name, text.byteInputStream()))
    }

    /** All disks of a small archive belong together; in a collection only those with matching names do. */
    private fun disksWith(chosen: String, names: List<String>): List<String> {
        val set = Files.Sets.of(chosen, names)
        return when {
            set.size > 1 -> set
            names.size <= 6 -> names
            else -> listOf(chosen)
        }.around(chosen)
    }

    private fun archivesBeside(archive: File): List<File> {
        val names = archive.parentFile?.list().orEmpty().filter { Files.isArchive(it) }
        return (Files.Sets.of(archive.name, names).around(archive.name) - archive.name).flatMap { name ->
            runCatching {
                val other = File(archive.parentFile, name)
                val floppies = Archive(other).entries().map { it.name }.filter { Files.isFloppy(it) }
                if (floppies.size == 1) copyEntries(other, floppies).values.toList() else emptyList()
            }.getOrDefault(emptyList())
        }
    }

    /** The emulator core keeps at most 20 images. */
    private fun List<String>.around(chosen: String): List<String> {
        val at = indexOf(chosen).coerceAtLeast(0)
        return drop((at - MAX_IMAGES / 2).coerceIn(0, maxOf(0, size - MAX_IMAGES))).take(MAX_IMAGES)
    }

    private fun String.folder() = substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }

    private fun copyEntries(archive: File, names: List<String>): Map<String, File> {
        val copies = HashMap<String, File>()
        Archive(archive).read(names) { name, data -> copies[name] = copy(name.substringAfterLast('/'), data) }
        return copies
    }

    /** The folder is named after the contents, so a game opened again finds what it saved. */
    private fun copy(name: String, data: InputStream): File {
        val temp = File.createTempFile("import", null, context.cacheDir)
        try {
            val crc = CRC32()
            CheckedInputStream(data, crc).let { from -> temp.outputStream().use { from.copyTo(it) } }
            val target = File(File(root, "%08x".format(crc.value)).apply { mkdirs() }, safe(name))
            if (!target.exists()) temp.inputStream().use { write(target, it) }
            return target
        } finally {
            temp.delete()
        }
    }

    private fun write(target: File, data: InputStream) {
        val temp = File(target.path + ".part")
        temp.outputStream().use { data.copyTo(it) }
        if (!temp.renameTo(target)) throw IOException("cannot write $target")
    }

    /** The core knows files by their ending, and TZX tapes only under the CPC's name for them. */
    private fun safe(name: String): String {
        val clean = name.substringAfterLast('/').replace(Regex("[\\\\:\\x00-\\x1f]"), "_").trimStart('.').ifEmpty { "game" }
        return if (Files.extension(clean) == "tzx") Files.stem(clean) + ".cdt" else clean
    }

    private companion object {
        const val MAX_IMAGES = 20
        const val COMMAND = "#COMMAND:"
    }
}
