package dev.cpchobby.emulator

import android.graphics.RectF

/** A key of the CPC. [label] is what it gives, [shifted] what it gives with SHIFT if the key names that too. */
class CpcKey(val label: String, val code: Int, val width: Float = 1f, val shifted: String? = null,
             val kind: Kind = Kind.MAIN) {
    /** The groups that the machines give different colours. */
    enum class Kind { MAIN, ESCAPE, CONTROL, RETURN, PAD }

    /** Where it is on the screen. RETURN has a second part below the first. */
    val rect = RectF()
    var lower: RectF? = null

    val isModifier get() = code == CpcKeys.SHIFT || code == CpcKeys.CONTROL
}

/** The keys, with the line and bit of the keyboard matrix as code, and the legends of the three languages. */
object CpcKeys {
    const val SHIFT = 0x25
    const val CONTROL = 0x27
    const val RETURN = 0x22

    enum class Language(val option: String, val picture: Int, val rows: List<String>) {
        ENGLISH("english", R.drawable.keyboard_en,
            listOf("1! 2\" 3# 4$ 5% 6& 7' 8( 9) 0_ -= ↑£", "Q W E R T Y U I O P @| [{", "A S D F G H J K L :* ;+ ]}", "Z X C V B N M ,< .> /? \\`")),
        FRENCH("french", R.drawable.keyboard_fr,
            listOf("&1 é2 \"3 '4 (5 ]6 è7 !8 ç9 à0 )[ -_", "A Z E R T Y U I O P ^| *<", "Q S D F G H J K L M ù% #>", "W X C V B N ,? ;. :/ =+ $`")),
        SPANISH("spanish", R.drawable.keyboard_es,
            listOf("1! 2\" 3# 4$ 5% 6& 7' 8( 9) 0_ -= ↑₧", "Q W E R T Y U I O P @| [*", "A S D F G H J K L Ñ ;: ]+", "Z X C V B N M ,< .> /? \\`")),
    }

    private val codes = listOf(
        listOf(0x80, 0x81, 0x71, 0x70, 0x61, 0x60, 0x51, 0x50, 0x41, 0x40, 0x31, 0x30),
        listOf(0x83, 0x73, 0x72, 0x62, 0x63, 0x53, 0x52, 0x43, 0x42, 0x33, 0x32, 0x21),
        listOf(0x85, 0x74, 0x75, 0x65, 0x64, 0x54, 0x55, 0x45, 0x44, 0x35, 0x34, 0x23),
        listOf(0x87, 0x77, 0x76, 0x67, 0x66, 0x56, 0x46, 0x47, 0x37, 0x36, 0x26),
    )

    private fun control(label: String, code: Int, width: Float = 1f) = CpcKey(label, code, width, kind = CpcKey.Kind.CONTROL)
    fun pad(label: String, code: Int, width: Float = 1f) = CpcKey(label, code, width, kind = CpcKey.Kind.PAD)

    /** The four rows above the space bar, each 15 keys wide; RETURN is in the second. */
    fun mainRows(language: Language): List<List<CpcKey>> {
        val typed = language.rows.mapIndexed { r, row ->
            row.split(' ').mapIndexed { i, s -> CpcKey(s.take(1), codes[r][i], shifted = s.drop(1).ifEmpty { null }) }
        }
        return listOf(
            listOf(CpcKey("ESC", 0x82, kind = CpcKey.Kind.ESCAPE)) + typed[0] + control("CLR", 0x20) + control("DEL", 0x97),
            listOf(control("TAB", 0x84, 1.5f)) + typed[1] + CpcKey("RETURN", RETURN, 1.5f, kind = CpcKey.Kind.RETURN),
            listOf(control("CAPS", 0x86, 1.75f)) + typed[2],
            listOf(control("SHIFT", SHIFT, 2.25f)) + typed[3] + control("SHIFT", SHIFT, 1.75f),
        )
    }

    fun control(width: Float) = control("CONTROL", CONTROL, width)
    fun copy(width: Float) = pad("COPY", 0x11, width)
    fun space(width: Float) = CpcKey(" ", 0x57, width)
    fun enter(width: Float) = control("ENTER", 0x06, width)

    /** f0 to f9 with the point, and the cursor keys, in the rows of the 6128. */
    val padRows get() = listOf(
        listOf(pad("f7", 0x12), pad("f8", 0x13), pad("f9", 0x03)),
        listOf(pad("f4", 0x24), pad("f5", 0x14), pad("f6", 0x04)),
        listOf(pad("f1", 0x15), pad("f2", 0x16), pad("f3", 0x05)),
        listOf(pad("f0", 0x17), pad("▲", 0x00), pad(".", 0x07)),
        listOf(pad("◀", 0x10), pad("▼", 0x02), pad("▶", 0x01)),
    )
}
