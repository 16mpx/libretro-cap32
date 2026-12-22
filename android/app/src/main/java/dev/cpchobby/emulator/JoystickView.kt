package dev.cpchobby.emulator

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** The touch joystick: an eight-way stick or D-pad, FIRE, the second fire button, and two keys that games often ask for. */
class JoystickView(context: Context) : View(context) {
    enum class Style { STICK, DPAD }

    /** A small button: a key with a [code], or a button of the joystick with a [pad] bit. */
    private class Extra(val label: String, val code: Int, val pad: Int = 0) { var x = 0f; var y = 0f; var down = false }

    private val face = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = EDGE }
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Ui.ACTIVE }
    private val legend = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MARK
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val arrow = Path()
    private val cross = Path()
    private val bar = Path()
    private val extras = listOf(Extra("SPACE", Keys.SPACE), Extra("ENTER", Keys.RETURN), Extra("FIRE 2", 0, Pad.FIRE2))
    private val directions = intArrayOf(Pad.RIGHT, Pad.RIGHT or Pad.DOWN, Pad.DOWN, Pad.DOWN or Pad.LEFT,
        Pad.LEFT, Pad.LEFT or Pad.UP, Pad.UP, Pad.UP or Pad.RIGHT)
    private val settings = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    private var radius = 0f
    private var fireRadius = 0f
    private var extraRadius = 0f
    private var padX = 0f
    private var padY = 0f
    private var fireX = 0f
    private var fireY = 0f
    private var mask = 0

    var style = Style.entries.find { it.name == settings.getString(STYLE, null) } ?: Style.STICK
        set(value) {
            field = value
            settings.edit().putString(STYLE, value.name).apply()
            invalidate()
        }

    /** While this is on, touches drag the parts to another place. */
    var moving = false
        set(value) { field = value; held = 0; invalidate() }
    private var held = 0  // 1 the stick, 2 FIRE
    private var grabX = 0f
    private var grabY = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = place()

    private val portrait get() = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    /** Places are kept in dp from the nearest corner, upright and lying screens apart. */
    private fun key(part: String) = "joystick_${if (portrait) "tall" else "wide"}_$part"

    private fun place() {
        if (width == 0 || height == 0) return
        val size = settings.getFloat(key("size"), 1f)
        radius = min(dp(84).toFloat(), min(height * 0.3f, width * 0.17f)) * size
        fireRadius = radius * 0.7f
        extraRadius = radius * 0.3f
        val inset = dp(28)
        // Below the machine's picture when the screen is upright, otherwise where thumbs are
        val low = if (portrait) height - radius - dp(16) else min(height * 0.62f, height - radius - dp(16))
        val unit = resources.displayMetrics.density
        fun saved(part: String, otherwise: Float) = settings.getFloat(key(part), Float.NaN).let { if (it.isNaN()) otherwise else it * unit }
        padX = saved("pad_x", radius + inset)
        padY = height - saved("pad_y", height - low)
        fireX = width - saved("fire_x", fireRadius + inset)
        fireY = height - saved("fire_y", height - low)
        settle()
    }

    /** Keeps every part on the screen and puts the three keys around FIRE. */
    private fun settle() {
        fun inside(value: Float, before: Float, after: Float, size: Int) = value.coerceIn(min(before, size / 2f), maxOf(size - after, size / 2f))
        padX = inside(padX, radius, radius, width)
        padY = inside(padY, radius, radius, height)
        val room = fireRadius + extraRadius * 2.5f
        fireX = inside(fireX, room, fireRadius, width)
        fireY = inside(fireY, room, fireRadius, height)
        extras.forEachIndexed { i, key ->
            val angle = PI * (0.98 + i * 0.27)  // an arc around the upper left of FIRE
            val reach = fireRadius + extraRadius * 1.5f
            key.x = fireX + (cos(angle) * reach).toFloat()
            key.y = fireY + (sin(angle) * reach).toFloat()
        }
        invalidate()
    }

    fun resize(step: Float) {
        val size = (settings.getFloat(key("size"), 1f) + step).coerceIn(0.6f, 1.6f)
        settings.edit().putFloat(key("size"), size).apply()
        place()
    }

    fun resetPlaces() {
        val edit = settings.edit()
        for (part in PARTS) edit.remove(key(part))
        edit.apply()
        place()
    }

    override fun onDraw(canvas: Canvas) {
        if (style == Style.STICK) drawStick(canvas) else drawCross(canvas)
        round(canvas, fireX, fireY, fireRadius, mask and Pad.FIRE != 0)
        write(canvas, "FIRE", fireX, fireY, fireRadius * 0.36f)
        for (key in extras) {
            round(canvas, key.x, key.y, extraRadius, key.down)
            write(canvas, key.label, key.x, key.y, extraRadius * if (key.label.length > 2) 0.48f else 0.7f)
        }
        if (moving) {
            frame.strokeWidth = dp(2).toFloat()
            frame.pathEffect = DashPathEffect(floatArrayOf(dp(8).toFloat(), dp(6).toFloat()), 0f)
            canvas.drawCircle(padX, padY, radius + dp(6), frame)
            canvas.drawCircle(fireX, fireY, fireRadius + dp(6), frame)
        }
    }

    private fun drawStick(canvas: Canvas) {
        round(canvas, padX, padY, radius, false)
        val x = (if (mask and Pad.RIGHT != 0) 1 else 0) - (if (mask and Pad.LEFT != 0) 1 else 0)
        val y = (if (mask and Pad.DOWN != 0) 1 else 0) - (if (mask and Pad.UP != 0) 1 else 0)
        ways(canvas)
        face.color = if (x != 0 || y != 0) PRESSED else MARK
        val throwing = radius * if (x != 0 && y != 0) 0.24f else 0.34f
        canvas.drawCircle(padX + x * throwing, padY + y * throwing, radius * 0.34f, face)
    }

    private fun drawCross(canvas: Canvas) {
        val half = radius * 0.34f
        val corner = radius * 0.12f
        cross.rewind()
        cross.addRoundRect(padX - radius, padY - half, padX + radius, padY + half, corner, corner, Path.Direction.CW)
        bar.rewind()
        bar.addRoundRect(padX - half, padY - radius, padX + half, padY + radius, corner, corner, Path.Direction.CW)
        cross.op(bar, Path.Op.UNION)
        face.color = FACE
        edge.strokeWidth = maxOf(2f, radius * 0.045f)
        canvas.drawPath(cross, face)
        canvas.drawPath(cross, edge)
        ways(canvas)
    }

    private fun round(canvas: Canvas, x: Float, y: Float, r: Float, down: Boolean) {
        face.color = if (down) PRESSED else FACE
        edge.strokeWidth = maxOf(2f, r * 0.045f)
        canvas.drawCircle(x, y, r, face)
        canvas.drawCircle(x, y, r, edge)
    }

    private fun ways(canvas: Canvas) {
        way(canvas, 0f, -1f, mask and Pad.UP != 0)
        way(canvas, 0f, 1f, mask and Pad.DOWN != 0)
        way(canvas, -1f, 0f, mask and Pad.LEFT != 0)
        way(canvas, 1f, 0f, mask and Pad.RIGHT != 0)
    }

    private fun way(canvas: Canvas, dx: Float, dy: Float, down: Boolean) {
        val tip = radius * 0.84f
        val base = radius * 0.62f
        val half = radius * 0.15f
        arrow.rewind()
        arrow.moveTo(padX + dx * tip, padY + dy * tip)
        arrow.lineTo(padX + dx * base - dy * half, padY + dy * base + dx * half)
        arrow.lineTo(padX + dx * base + dy * half, padY + dy * base - dx * half)
        arrow.close()
        face.color = if (down) PRESSED else MARK
        canvas.drawPath(arrow, face)
    }

    private fun write(canvas: Canvas, s: String, x: Float, y: Float, size: Float) {
        legend.textSize = size
        canvas.drawText(s, x, y - (legend.ascent() + legend.descent()) / 2, legend)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (moving) return drag(event)
        var next = 0
        val pressed = HashSet<Extra>()
        val lifted = when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> event.actionIndex
            else -> -1
        }
        if (event.actionMasked != MotionEvent.ACTION_CANCEL) for (i in 0 until event.pointerCount) {
            if (i == lifted) continue
            val x = event.getX(i)
            val y = event.getY(i)
            val dx = x - padX
            val dy = y - padY
            if (nearFire(x, y)) {
                val key = extras.find { hypot(x - it.x, y - it.y) < extraRadius * 1.25f }
                // Anywhere else on this side fires, so a thumb needs no aim
                if (key != null) { pressed += key; next = next or key.pad } else next = next or Pad.FIRE
            } else if (hypot(dx, dy) > radius * 0.25f) {
                next = next or directions[(atan2(dy, dx) / (PI / 4)).roundToInt().mod(8)]
            }
        }
        for (key in extras) if (key.down != key in pressed) {
            key.down = key in pressed
            if (key.code != 0) Host.key(key.code, key.down)
            invalidate()
        }
        if (next != mask) {
            mask = next
            Pad.setTouch(mask)
            invalidate()
        }
        return true
    }

    /** The side of the screen decides, or what is nearer when both parts are on the same side. */
    private fun nearFire(x: Float, y: Float): Boolean {
        val half = width / 2f
        return if (padX < half && fireX > half) x > half
        else hypot(x - fireX, y - fireY) < hypot(x - padX, y - padY)
    }

    private fun drag(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                held = if (nearFire(event.x, event.y)) 2 else 1
                grabX = event.x - if (held == 2) fireX else padX
                grabY = event.y - if (held == 2) fireY else padY
            }
            MotionEvent.ACTION_MOVE -> if (held != 0) {
                if (held == 2) { fireX = event.x - grabX; fireY = event.y - grabY }
                else { padX = event.x - grabX; padY = event.y - grabY }
                settle()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (held != 0) {
                held = 0
                val unit = resources.displayMetrics.density
                settings.edit().putFloat(key("pad_x"), padX / unit).putFloat(key("pad_y"), (height - padY) / unit)
                    .putFloat(key("fire_x"), (width - fireX) / unit).putFloat(key("fire_y"), (height - fireY) / unit).apply()
            }
        }
        return true
    }

    fun release() {
        extras.filter { it.down }.forEach { it.down = false; if (it.code != 0) Host.key(it.code, false) }
        mask = 0
        Pad.clear()
        invalidate()
    }

    private companion object {
        const val STYLE = "joystick_style"
        val PARTS = listOf("size", "pad_x", "pad_y", "fire_x", "fire_y")
        const val FACE = 0x59202028
        const val EDGE = 0x88ededf2.toInt()
        const val MARK = 0x99ededf2.toInt()
        const val PRESSED = 0xcc00b0c8.toInt()
    }
}
