package dev.cpchobby.emulator

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface

/** The colours of some keys: of their top, of the front below it, and of the legend. */
class KeyColour(val top: Pair<Int, Int>, val skirt: Pair<Int, Int>, val ink: Int) {
    constructor(top: Pair<String, String>, skirt: Pair<String, String>, ink: String) :
        this(parse(top), parse(skirt), Color.parseColor(ink))

    private companion object {
        fun parse(pair: Pair<String, String>) = Color.parseColor(pair.first) to Color.parseColor(pair.second)
    }
}

private val GREY = KeyColour("#b9b8b6" to "#a3a2a1", "#82817f" to "#605f5e", "#232327")

/** The CPC 464 has coloured keys, the later machines have greys. */
enum class KeyColours(val case: Pair<String, String>, val well: String, val main: KeyColour, val escape: KeyColour,
                      val control: KeyColour, val enter: KeyColour, val pad: KeyColour) {
    CPC464("#35363a" to "#26272a", "#121315",
        main = KeyColour("#55575d" to "#44464b", "#36383c" to "#232427", "#f4f4f2"),
        escape = KeyColour("#e2323c" to "#c41f2b", "#94131d" to "#6a0c13", "#ffffff"),
        control = KeyColour("#25a853" to "#17903f", "#0f6a2d" to "#094a1e", "#ffffff"),
        enter = KeyColour("#4a5fd0" to "#3547b2", "#26348a" to "#192463", "#ffffff"),
        pad = KeyColour("#6b6e76" to "#5a5d64", "#44464c" to "#2f3135", "#ffffff")),
    CPC6128("#4b4b4e" to "#38383b", "#1c1c1e",
        main = KeyColour("#e9e6de" to "#d6d2c8", "#bab6ac" to "#928e85", "#2c2c30"),
        escape = GREY, control = GREY, enter = GREY, pad = GREY);

    /** A modifier that is down. */
    val held = KeyColour("#e08a1e" to "#c87410", "#91520a" to "#6a3b06", "#ffffff")

    fun of(key: CpcKey) = when (key.kind) {
        CpcKey.Kind.MAIN -> main
        CpcKey.Kind.ESCAPE -> escape
        CpcKey.Kind.CONTROL -> control
        CpcKey.Kind.RETURN -> enter
        CpcKey.Kind.PAD -> pad
    }
}

/**
 * A keyboard drawn like those of the C64 Hobby Emulator. Upright, the function keys have a row at the top and the
 * cursor keys are beside the space bar, which leaves more width for each key.
 */
@SuppressLint("ViewConstructor")
class DrawnKeyboard(context: Context, language: CpcKeys.Language, private val colours: KeyColours) : KeyboardView(context) {
    /** Across, everything is in key widths; down in key heights, plus a [gap] in key widths for the rows under it. */
    private class Place(val key: CpcKey, val x: Float, val row: Int, val gap: Float)
    private class Well(val x: Float, val row: Int, val width: Float, val rows: Int, val gap: Float)
    private class Plan(val width: Float, val rows: Int, val gap: Float, val places: List<Place>, val wells: List<Well>)

    private fun row(keys: List<CpcKey>, x: Float, row: Int, gap: Float = 0f): List<Place> {
        var at = x
        return keys.map { Place(it, at, row, gap).also { _ -> at += it.width } }
    }

    private fun block(language: CpcKeys.Language, row: Int, gap: Float) =
        CpcKeys.mainRows(language).flatMapIndexed { r, keys -> row(keys, 0f, row + r, gap) }

    private val wide = Plan(18.25f, 5, 0f,
        block(language, 0, 0f) +
            row(listOf(CpcKeys.control(2f), CpcKeys.copy(1.5f), CpcKeys.space(8.5f), CpcKeys.enter(3f)), 0f, 4) +
            CpcKeys.padRows.flatMapIndexed { r, keys -> row(keys, 15.25f, r) },
        listOf(Well(0f, 0, 15f, 5, 0f), Well(15.25f, 0, 3f, 5, 0f)))

    private val tall = CpcKeys.padRows.flatten().associateBy { it.label }.let { pad ->
        fun keys(labels: String) = labels.split(' ').map { CpcKeys.pad(it, pad.getValue(it).code, 1.25f) }
        Plan(15f, 6, 0.22f,
            row(keys("f1 f2 f3 f4 f5 f6 f7 f8 f9 f0 .") + CpcKeys.copy(1.25f), 0f, 0) +
                block(language, 1, 0.22f) +
                row(listOf(CpcKeys.control(2f), CpcKeys.space(6f), CpcKeys.enter(2f)) + keys("◀ ▲ ▼ ▶"), 0f, 5, 0.22f),
            listOf(Well(0f, 0, 15f, 1, 0f), Well(0f, 1, 15f, 5, 0.22f)))
    }

    private var plan = tall
    override val keys get() = plan.places.map { it.key }
    override val reach get() = unit / 2

    private var unit = 1f
    private var keyHeight = 1f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.argb(31, 255, 255, 255)
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val bold = Typeface.create("sans-serif", Typeface.BOLD)
    private val path = Path()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        plan = if (portrait) tall else wide
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val u = w / (plan.width + 2 * MARGIN)
        val key = if (portrait) 1.28f else 0.92f
        setMeasuredDimension(w, heightFor(u * (plan.rows * key + plan.gap + 2 * MARGIN)))
    }

    private fun x(at: Float) = (MARGIN + at) * unit
    private fun y(row: Int, gap: Float) = (MARGIN + gap) * unit + row * keyHeight

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        unit = width / (plan.width + 2 * MARGIN)
        keyHeight = (height - unit * (2 * MARGIN + plan.gap)) / plan.rows
        for (p in plan.places) {
            val end = x(p.x + p.key.width)
            p.key.rect.set(x(p.x), y(p.row, p.gap), end, y(p.row + 1, p.gap))
            if (p.key.kind == CpcKey.Kind.RETURN)
                p.key.lower = RectF(x(p.x + 0.25f), y(p.row + 1, p.gap), end, y(p.row + 2, p.gap))
        }
    }

    private fun shade(colours: Pair<Int, Int>, top: Float, bottom: Float) {
        fill.shader = LinearGradient(0f, top, 0f, bottom, colours.first, colours.second, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        shade(Color.parseColor(colours.case.first) to Color.parseColor(colours.case.second), 0f, height.toFloat())
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        fill.shader = null
        fill.color = Color.parseColor(colours.well)
        val m = unit * 0.12f
        for (w in plan.wells) canvas.drawRoundRect(x(w.x) - m, y(w.row, w.gap) - m, x(w.x + w.width) + m,
            y(w.row + w.rows, w.gap) + m, m, m, fill)
        for (p in plan.places) drawKey(canvas, p.key)
    }

    private fun drawKey(canvas: Canvas, key: CpcKey) {
        val gap = unit * 0.035f
        val inset = unit * 0.08f
        val colour = if (lit(key)) colours.held else colours.of(key)
        val space = key.label == " "
        // A pressed key sinks: its top moves down over the front
        val front = (keyHeight - 2 * gap) * (if (space) 0.16f else 0.2f)
        val sink = if (pressed(key)) front * 0.5f else 0f
        val left = key.rect.left + gap
        val right = key.rect.right - gap
        val top = key.rect.top + gap
        val bottom = (key.lower ?: key.rect).bottom - gap
        val faceTop = top + unit * 0.03f + sink
        val faceBottom = bottom - front + sink

        shade(colour.skirt, top, bottom)
        shape(key, left, top, right, bottom, key.rect.bottom - gap, gap, unit * 0.09f)
        canvas.drawPath(path, fill)
        shade(colour.top, faceTop, faceBottom)
        shape(key, left + inset, faceTop, right - inset, faceBottom, key.rect.bottom - gap - front + sink, gap + inset, unit * 0.11f)
        canvas.drawPath(path, fill)
        canvas.drawPath(path, edge)
        fill.shader = null
        if (space) return

        val lower = key.lower
        val cx = ((lower?.left?.plus(gap) ?: left) + right) / 2
        val cy = if (lower == null) (faceTop + faceBottom) / 2 else (lower.top + faceBottom) / 2
        val size = unit * minOf(1.12f, keyHeight / (unit * 0.92f))  // smaller legends on squeezed keys
        val room = right - (lower?.left ?: left) - unit * 0.22f
        fun write(s: String, y: Float, scale: Float, face: Typeface = medium, alpha: Int = 255) {
            text.typeface = face
            text.textSize = scale * size
            text.color = colour.ink
            text.alpha = alpha
            val length = text.measureText(s)
            if (length > room) text.textSize *= room / length
            canvas.drawText(s, cx, y + text.textSize * 0.36f, text)
        }
        val arrow = ARROWS.indexOf(key.label)
        when {
            arrow >= 0 -> drawArrow(canvas, cx, cy, size * 0.2f, arrow * 90f, colour.ink)
            key.shifted != null -> {
                val roomy = keyHeight > unit * 1.2f
                // While SHIFT is down, what the keys don't give now is dimmed
                write(key.label, cy + size * (if (roomy) 0.2f else 0.15f), 0.4f, alpha = if (shifted) 90 else 255)
                write(key.shifted, cy - size * (if (roomy) 0.27f else 0.2f), 0.29f)
            }
            key.label.length > 2 -> write(key.label, cy, if (lower == null) 0.3f else 0.24f, bold)
            else -> write(key.label, cy, if (key.label.length == 2) 0.38f else 0.5f)
        }
    }

    /** The outline of a key: a rounded box, or for RETURN one with a narrower part from [step] on down. */
    private fun shape(key: CpcKey, l: Float, t: Float, r: Float, b: Float, step: Float, margin: Float, radius: Float) {
        path.rewind()
        path.addRoundRect(l, t, r, if (key.lower == null) b else step, radius, radius, Path.Direction.CW)
        key.lower?.let {
            part.rewind()
            part.addRoundRect(it.left + margin, t, r, b, radius, radius, Path.Direction.CW)
            path.op(part, Path.Op.UNION)
        }
    }
    private val part = Path()

    private fun drawArrow(canvas: Canvas, cx: Float, cy: Float, size: Float, turn: Float, ink: Int) {
        path.rewind()
        path.moveTo(0f, -size)
        path.lineTo(size, size * 0.75f)
        path.lineTo(-size, size * 0.75f)
        path.close()
        fill.color = ink
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(turn)
        canvas.drawPath(path, fill)
        canvas.restore()
    }

    private companion object {
        const val MARGIN = 0.28f
        const val ARROWS = "▲▶▼◀"  // each a quarter turn from the one before
    }
}
