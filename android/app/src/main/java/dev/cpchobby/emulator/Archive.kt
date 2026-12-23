package dev.cpchobby.emulator

import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Reads zip and 7z files. Entry names are only labels here: nothing is written to a path taken from them. */
class Archive(private val file: File) {
    class Entry(val name: String, val size: Long)

    private val isSevenZip = Files.extension(file.name) == "7z"

    fun entries(): List<Entry> {
        val found = ArrayList<Entry>()
        if (isSevenZip) SevenZFile.builder().setFile(file).get().use { archive ->
            for (e in archive.entries) if (!e.isDirectory && e.name != null) found += Entry(e.name, e.size)
        } else ZipFile.builder().setFile(file).get().use { archive ->
            for (e in archive.entries) if (!e.isDirectory) found += Entry(e.name, e.size)
        }
        return found.filterNot { it.name.startsWith("__MACOSX/") }.sortedWith(compareBy(Files.naturally) { it.name })
    }

    /** Calls [use] for each of the [wanted] entries, in the order of the archive. */
    fun read(wanted: Collection<String>, use: (String, InputStream) -> Unit) {
        val left = wanted.toHashSet()
        if (isSevenZip) SevenZFile.builder().setFile(file).get().use { archive ->
            while (left.isNotEmpty()) {
                val e = archive.nextEntry ?: break
                if (left.remove(e.name)) use(e.name, archive.getInputStream(e))
            }
        } else ZipFile.builder().setFile(file).get().use { archive ->
            for (name in wanted.distinct()) {
                val e = archive.getEntry(name) ?: continue
                archive.getInputStream(e).use { use(name, it) }
                left.remove(name)
            }
        }
        if (left.isNotEmpty()) throw IOException("missing in archive: $left")
    }
}
