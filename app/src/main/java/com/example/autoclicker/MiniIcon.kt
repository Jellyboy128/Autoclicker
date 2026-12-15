package com.example.autoclicker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

class MiniIcon(ctx: Context, private val kind: Int) : View(ctx) {
    companion object {
        const val COPY = 0
        const val SAVE = 1
        const val LOAD = 2
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val u = width / 28f
        val cx = width / 2f
        val cy = height / 2f
        val bg = Color.parseColor("#81D4FA")
        val ink = Color.parseColor("#01579B")

        paint.style = Paint.Style.FILL
        paint.color = bg
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

        paint.strokeWidth = 1.5f * u
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND

        if (kind == COPY) {
            // задняя страница
            rect.set(cx - 6f * u, cy - 7f * u, cx + 2f * u, cy + 3f * u)
            paint.style = Paint.Style.STROKE
            paint.color = ink
            c.drawRoundRect(rect, 1.5f * u, 1.5f * u, paint)
            // передняя страница: сначала заливка цветом кнопки, чтобы закрыть линии под ней
            rect.set(cx - 2f * u, cy - 3f * u, cx + 6f * u, cy + 7f * u)
            paint.style = Paint.Style.FILL
            paint.color = bg
            c.drawRoundRect(rect, 1.5f * u, 1.5f * u, paint)
            paint.style = Paint.Style.STROKE
            paint.color = ink
            c.drawRoundRect(rect, 1.5f * u, 1.5f * u, paint)
        } else if (kind == LOAD) {
            paint.style = Paint.Style.STROKE
            paint.color = ink
            c.drawLine(cx, cy + 2f * u, cx, cy - 6f * u, paint)
            path.reset()
            path.moveTo(cx - 4f * u, cy - 2f * u)
            path.lineTo(cx, cy - 6.5f * u)
            path.lineTo(cx + 4f * u, cy - 2f * u)
            c.drawPath(path, paint)
            path.reset()
            path.moveTo(cx - 6f * u, cy + 4f * u)
            path.lineTo(cx - 6f * u, cy + 7f * u)
            path.lineTo(cx + 6f * u, cy + 7f * u)
            path.lineTo(cx + 6f * u, cy + 4f * u)
            c.drawPath(path, paint)
        } else {
            paint.style = Paint.Style.STROKE
            paint.color = ink
            c.drawLine(cx, cy - 7f * u, cx, cy + 2f * u, paint)
            path.reset()
            path.moveTo(cx - 4f * u, cy - 2f * u)
            path.lineTo(cx, cy + 2.5f * u)
            path.lineTo(cx + 4f * u, cy - 2f * u)
            c.drawPath(path, paint)
            path.reset()
            path.moveTo(cx - 6f * u, cy + 4f * u)
            path.lineTo(cx - 6f * u, cy + 7f * u)
            path.lineTo(cx + 6f * u, cy + 7f * u)
            path.lineTo(cx + 6f * u, cy + 4f * u)
            c.drawPath(path, paint)
        }
    }
}
