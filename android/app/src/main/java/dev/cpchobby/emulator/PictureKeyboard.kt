package dev.cpchobby.emulator

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

/** The keyboard that the core draws into its picture elsewhere, from the same artwork, in a place of its own. */
@SuppressLint("ViewConstructor")
class PictureKeyboard(context: Context, language: CpcKeys.Language) : KeyboardView(context) {
    private val picture = BitmapFactory.decodeResource(resources, language.picture,
        BitmapFactory.Options().apply { inScaled = false })
    private val sharp = Paint().apply { isFilterBitmap = false }  // the pixels keep their edges
    private val paint = Paint()
    private val frame = Paint().apply { style = Paint.Style.STROKE; color = HELD }
    private val whole = RectF()

    /** Keys and their left edges and widths, as in keyboard_positions in libretro/retro_keyboard.c. */
    private class Spot(val key: CpcKey, val x: Int, val row: Int, val width: Int)
    private val spots = ArrayList<Spot>()

    override val keys = ArrayList<CpcKey>()
    override val reach get() = width / WIDTH * KEY / 2

    init {
        val main = CpcKeys.mainRows(language)
        val bottom = listOf(CpcKeys.control(1f), CpcKeys.copy(1f), CpcKeys.space(1f), CpcKeys.enter(1f))
        // The first and the last keys of the rows have widths of their own
        val widths = listOf(21 to 19, 32 to 29, 38 to 23, 48 to 33)
        val pad = CpcKeys.padRows
        for (r in 0..4) {
            var x = 2
            fun put(key: CpcKey, width: Int) {
                spots += Spot(key, x, r, width)
                x += width + GAP
            }
            if (r == 4) bottom.zip(listOf(38, 36, 168, 65)).forEach { (key, width) -> put(key, width) }
            else {
                val row = if (r == 2) main[2] + main[1].last() else main[r]  // RETURN reaches into the third row
                row.forEachIndexed { i, key ->
                    put(key, if (i == 0) widths[r].first else if (i == row.lastIndex) widths[r].second else KEY)
                }
            }
            pad[r].forEach { put(it, KEY) }
        }
        keys += spots.map { it.key }.distinct()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        // Taller keys than in the picture, where there is room for them
        setMeasuredDimension(w, heightFor(w / WIDTH * HEIGHT * if (portrait) 1.35f else 1f))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val sx = width / WIDTH
        val sy = height / HEIGHT
        whole.set(0f, 0f, width.toFloat(), height.toFloat())
        for (s in spots) {
            val y = 12 + s.row * 19
            val place = if (s.key.code == CpcKeys.RETURN && s.row == 2) RectF().also { s.key.lower = it } else s.key.rect
            place.set(s.x * sx, y * sy, (s.x + s.width) * sx, (y + 16) * sy)
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawBitmap(picture, null, whole, sharp)
        val sx = width / WIDTH
        val sy = height / HEIGHT
        if (light) {
            paint.color = LIGHT
            canvas.drawRect(369 * sx, 4 * sy, 376 * sx, 7 * sy, paint)
        }
        paint.color = PRESSED
        frame.strokeWidth = 2 * sx
        for (key in keys) for (place in listOfNotNull(key.rect, key.lower)) {
            if (lit(key)) canvas.drawRect(place, frame)
            if (pressed(key)) canvas.drawRect(place, paint)
        }
    }

    private companion object {
        const val WIDTH = 384f
        const val HEIGHT = 108f
        const val KEY = 18
        const val GAP = 3
        const val LIGHT = 0xffea0022.toInt()
        const val PRESSED = 0x66ffffff
        const val HELD = 0xffff9a1f.toInt()
    }
}
