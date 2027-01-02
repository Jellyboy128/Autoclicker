package com.example.autoclicker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

class PickerView(ctx: Context, private val bmp: Bitmap) : View(ctx) {
    private class Mark(
        val area: Boolean,
        val x1: Int,
        val y1: Int,
        val x2: Int,
        val y2: Int,
        val name: String,
        val name2: String,
        val note: String
    )

    var onChange: (() -> Unit)? = null
    var mode = 0
        private set

    private val d = ctx.resources.displayMetrics.density
    private val marks = ArrayList<Mark>()
    private var touching = false
    private var tx = 0
    private var ty = 0
    private var cornerSet = false
    private var cx1 = 0
    private var cy1 = 0

    private val bmpPaint = Paint()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cellPaint = Paint()
    private val dst = RectF()
    private val box = RectF()
    private val loupe = Path()

    fun setMode(m: Int) {
        mode = m
        cornerSet = false
        invalidate()
    }

    fun undo() {
        if (cornerSet) {
            cornerSet = false
        } else if (marks.isNotEmpty()) {
            marks.removeAt(marks.size - 1)
            onChange?.invoke()
        }
        invalidate()
    }

    fun crops(): List<Bitmap> = marks.filter { it.area }.map {
        val l = minOf(it.x1, it.x2)
        val t = minOf(it.y1, it.y2)
        Bitmap.createBitmap(bmp, l, t, maxOf(it.x1, it.x2) - l + 1, maxOf(it.y1, it.y2) - t + 1)
    }

    fun text(): String = marks.joinToString("\n") {
        if (it.area) {
            "point(${it.name}, ${it.x1}, ${it.y1}); point(${it.name2}, ${it.x2}, ${it.y2});"
        } else {
            "point(${it.name}, ${it.x1}, ${it.y1}); // ${it.note}"
        }
    }

    private fun hex(x: Int, y: Int): String = String.format("#%06X", bmp.getPixel(x, y) and 0xFFFFFF)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (width == 0 || height == 0) return true
        val bx = (e.x * bmp.width / width).toInt().coerceIn(0, bmp.width - 1)
        val by = (e.y * bmp.height / height).toInt().coerceIn(0, bmp.height - 1)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                touching = true
                tx = bx
                ty = by
            }
            MotionEvent.ACTION_UP -> {
                touching = false
                commit(bx, by)
            }
            MotionEvent.ACTION_CANCEL -> {
                touching = false
            }
        }
        invalidate()
        return true
    }

    private fun commit(x: Int, y: Int) {
        if (mode == 0) {
            val n = marks.count { !it.area } + 1
            marks.add(Mark(false, x, y, 0, 0, "p$n", "", hex(x, y)))
            onChange?.invoke()
        } else if (!cornerSet) {
            cornerSet = true
            cx1 = x
            cy1 = y
        } else {
            cornerSet = false
            val k = marks.count { it.area } + 1
            marks.add(Mark(true, cx1, cy1, x, y, "r${k}a", "r${k}b", ""))
            onChange?.invoke()
        }
    }

    override fun onDraw(c: Canvas) {
        dst.set(0f, 0f, width.toFloat(), height.toFloat())
        c.drawBitmap(bmp, null, dst, bmpPaint)
        val sx = width.toFloat() / bmp.width
        val sy = height.toFloat() / bmp.height
        for (m in marks) drawMark(c, m, sx, sy)
        if (cornerSet) {
            dot(c, cx1 * sx, cy1 * sy, "#00E5FF")
            if (touching) rectOutline(c, cx1 * sx, cy1 * sy, tx * sx, ty * sy)
        }
        if (touching) {
            // прицел на весь экран: по нему удобно ровнять края скруглённых объектов
            val px = (tx + 0.5f) * sx
            val py = (ty + 0.5f) * sy
            crosshair(c, px, py, 0f, 0f, width.toFloat(), height.toFloat(), 6 * d)
            drawLoupe(c, sx, sy)
        }
    }

    // четыре луча от точки до границ, с просветом в середине, чтобы не закрывать сам пиксель
    private fun crosshair(c: Canvas, x: Float, y: Float, l: Float, t: Float, r: Float, b: Float, gap: Float) {
        linePaint.style = Paint.Style.STROKE
        for ((w, color) in listOf(2.5f * d to Color.parseColor("#80000000"), 1f * d to Color.WHITE)) {
            linePaint.strokeWidth = w
            linePaint.color = color
            c.drawLine(l, y, x - gap, y, linePaint)
            c.drawLine(x + gap, y, r, y, linePaint)
            c.drawLine(x, t, x, y - gap, linePaint)
            c.drawLine(x, y + gap, x, b, linePaint)
        }
    }

    private fun dot(c: Canvas, x: Float, y: Float, color: String) {
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = Color.parseColor(color)
        c.drawCircle(x, y, 5 * d, fillPaint)
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 2 * d
        linePaint.color = Color.WHITE
        c.drawCircle(x, y, 5 * d, linePaint)
    }

    private fun rectOutline(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) {
        val l = minOf(x1, x2)
        val t = minOf(y1, y2)
        val r = maxOf(x1, x2)
        val b = maxOf(y1, y2)
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = Color.parseColor("#2600E5FF")
        c.drawRect(l, t, r, b, fillPaint)
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 2 * d
        linePaint.color = Color.parseColor("#00E5FF")
        c.drawRect(l, t, r, b, linePaint)
    }

    private fun label(c: Canvas, s: String, x: Float, y: Float) {
        textPaint.textSize = 13 * d
        textPaint.color = Color.WHITE
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.setShadowLayer(3 * d, 0f, 0f, Color.BLACK)
        c.drawText(s, x, y, textPaint)
        textPaint.clearShadowLayer()
    }

    private fun drawMark(c: Canvas, m: Mark, sx: Float, sy: Float) {
        if (m.area) {
            rectOutline(c, m.x1 * sx, m.y1 * sy, m.x2 * sx, m.y2 * sy)
            dot(c, m.x1 * sx, m.y1 * sy, "#00E5FF")
            dot(c, m.x2 * sx, m.y2 * sy, "#00E5FF")
            label(c, m.name, m.x1 * sx + 8 * d, m.y1 * sy - 8 * d)
            label(c, m.name2, m.x2 * sx + 8 * d, m.y2 * sy - 8 * d)
        } else {
            dot(c, m.x1 * sx, m.y1 * sy, "#FF1744")
            label(c, m.name, m.x1 * sx + 8 * d, m.y1 * sy - 8 * d)
        }
    }

    private fun drawLoupe(c: Canvas, sx: Float, sy: Float) {
        val r = 64 * d
        val fx = tx * sx
        val fy = ty * sy
        var ly = fy - 120 * d
        if (ly - r < 90 * d) ly = fy + 120 * d
        val lx = fx.coerceIn(r + 8 * d, width - r - 8 * d)
        val n = 21
        val half = 10
        val cs = 2 * r / n

        loupe.reset()
        loupe.addCircle(lx, ly, r, Path.Direction.CW)
        c.save()
        c.clipPath(loupe)
        for (j in 0 until n) {
            for (i in 0 until n) {
                val px = tx - half + i
                val py = ty - half + j
                cellPaint.color = if (px >= 0 && py >= 0 && px < bmp.width && py < bmp.height) {
                    bmp.getPixel(px, py)
                } else {
                    Color.BLACK
                }
                val l = lx - r + i * cs
                val t = ly - r + j * cs
                c.drawRect(l, t, l + cs + 0.5f, t + cs + 0.5f, cellPaint)
            }
        }
        // тот же прицел внутри лупы
        crosshair(c, lx, ly, lx - r, ly - r, lx + r, ly + r, cs / 2)
        c.restore()

        val cl = lx - r + half * cs
        val ct = ly - r + half * cs
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 3 * d
        linePaint.color = Color.BLACK
        c.drawRect(cl, ct, cl + cs, ct + cs, linePaint)
        linePaint.strokeWidth = 1.5f * d
        linePaint.color = Color.WHITE
        c.drawRect(cl, ct, cl + cs, ct + cs, linePaint)

        linePaint.strokeWidth = 4 * d
        linePaint.color = Color.BLACK
        c.drawCircle(lx, ly, r, linePaint)
        linePaint.strokeWidth = 2 * d
        linePaint.color = Color.WHITE
        c.drawCircle(lx, ly, r, linePaint)

        val info = "$tx, $ty  " + hex(tx, ty)
        textPaint.textSize = 14 * d
        textPaint.textAlign = Paint.Align.CENTER
        val w = textPaint.measureText(info) + 20 * d
        var top = ly + r + 10 * d
        if (top + 26 * d > height) top = ly - r - 36 * d
        box.set(lx - w / 2, top, lx + w / 2, top + 26 * d)
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = Color.parseColor("#CC000000")
        c.drawRoundRect(box, 8 * d, 8 * d, fillPaint)
        textPaint.color = Color.WHITE
        c.drawText(info, lx, top + 19 * d, textPaint)
    }
}
