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
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val s = width / 36f
        val cx = width / 2f
        val cy = height / 2f
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#81D4FA")
        c.drawRect(s, s, width - s, height - s, paint)
        paint.color = Color.parseColor("#01579B")
        if (kind == COPY) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * s
            rect.set(cx - 8f * s, cy - 9f * s, cx + 3f * s, cy + 4f * s)
            c.drawRoundRect(rect, 2f * s, 2f * s, paint)
            paint.style = Paint.Style.FILL
            rect.set(cx - 3f * s, cy - 4f * s, cx + 8f * s, cy + 9f * s)
            c.drawRoundRect(rect, 2f * s, 2f * s, paint)
        } else {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f * s
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            c.drawLine(cx, cy - 9f * s, cx, cy + 3f * s, paint)
            path.reset()
            path.moveTo(cx - 6f * s, cy - 3f * s)
            path.lineTo(cx, cy + 3f * s)
            path.lineTo(cx + 6f * s, cy - 3f * s)
            c.drawPath(path, paint)
            path.reset()
            path.moveTo(cx - 8f * s, cy + 6f * s)
            path.lineTo(cx - 8f * s, cy + 9f * s)
            path.lineTo(cx + 8f * s, cy + 9f * s)
            path.lineTo(cx + 8f * s, cy + 6f * s)
            c.drawPath(path, paint)
        }
    }
}
