package com.example.autoclicker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout

object PanelPrefs {
    private fun p(c: Context) = c.getSharedPreferences("autoclicker", Context.MODE_PRIVATE)

    fun x(c: Context, def: Int): Int = p(c).getInt("panel_x", def)
    fun y(c: Context, def: Int): Int = p(c).getInt("panel_y", def)

    fun save(c: Context, x: Int, y: Int) {
        p(c).edit().putInt("panel_x", x).putInt("panel_y", y).apply()
    }
}

class PanelLayout(ctx: Context) : LinearLayout(ctx) {
    var onTouchStart: (() -> Unit)? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) onTouchStart?.invoke()
        return super.dispatchTouchEvent(ev)
    }
}

class IconButton(ctx: Context, var kind: Int) : View(ctx) {
    companion object {
        const val PLAY = 0
        const val STOP = 1
        const val PIPETTE = 2
        const val CLOSE = 3
        const val GRIP = 4
        const val SAVE = 5
    }

    var bgColor: Int = Color.parseColor("#81D4FA")
    var ink: Int = Color.parseColor("#01579B")

    private val density = ctx.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()

    override fun onMeasure(w: Int, h: Int) {
        val s = (42 * density).toInt()
        setMeasuredDimension(s, s)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val cx = w / 2f
        val cy = height / 2f
        val s = w / 44f
        if (kind != GRIP) {
            paint.style = Paint.Style.FILL
            paint.color = bgColor
            c.drawCircle(cx, cy, w / 2f - s, paint)
        }
        paint.color = ink
        paint.style = Paint.Style.FILL
        when (kind) {
            PLAY -> {
                path.reset()
                path.moveTo(cx - 6f * s, cy - 9f * s)
                path.lineTo(cx - 6f * s, cy + 9f * s)
                path.lineTo(cx + 10f * s, cy)
                path.close()
                c.drawPath(path, paint)
            }
            STOP -> {
                rect.set(cx - 8f * s, cy - 8f * s, cx + 8f * s, cy + 8f * s)
                c.drawRoundRect(rect, 2f * s, 2f * s, paint)
            }
            CLOSE -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.5f * s
                paint.strokeCap = Paint.Cap.ROUND
                c.drawLine(cx - 7f * s, cy - 7f * s, cx + 7f * s, cy + 7f * s, paint)
                c.drawLine(cx - 7f * s, cy + 7f * s, cx + 7f * s, cy - 7f * s, paint)
            }
            GRIP -> {
                for (col in -1..1 step 2) {
                    for (row in -1..1) {
                        c.drawCircle(cx + col * 4f * s, cy + row * 7f * s, 1.8f * s, paint)
                    }
                }
            }
            SAVE -> {
                // дискета
                path.reset()
                path.moveTo(cx - 10f * s, cy - 10f * s)
                path.lineTo(cx + 5f * s, cy - 10f * s)
                path.lineTo(cx + 10f * s, cy - 5f * s)
                path.lineTo(cx + 10f * s, cy + 10f * s)
                path.lineTo(cx - 10f * s, cy + 10f * s)
                path.close()
                c.drawPath(path, paint)
                paint.color = bgColor
                c.drawRect(cx - 6f * s, cy - 8f * s, cx + 3f * s, cy - 3f * s, paint)
                c.drawRect(cx - 6f * s, cy + 1f * s, cx + 6f * s, cy + 8f * s, paint)
            }
            PIPETTE -> {
                c.save()
                c.rotate(45f, cx, cy)
                val oy = cy + 2.5f * s
                c.drawCircle(cx, oy - 13f * s, 5f * s, paint)
                rect.set(cx - 6.5f * s, oy - 9f * s, cx + 6.5f * s, oy - 6f * s)
                c.drawRoundRect(rect, 1.5f * s, 1.5f * s, paint)
                rect.set(cx - 3.5f * s, oy - 6f * s, cx + 3.5f * s, oy + 7f * s)
                c.drawRoundRect(rect, 1.5f * s, 1.5f * s, paint)
                path.reset()
                path.moveTo(cx - 3.5f * s, oy + 7f * s)
                path.lineTo(cx + 3.5f * s, oy + 7f * s)
                path.lineTo(cx, oy + 13f * s)
                path.close()
                c.drawPath(path, paint)
                c.restore()
            }
        }
    }
}
