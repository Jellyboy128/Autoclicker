package com.example.autoclicker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

class ChevronStrip(ctx: Context) : View(ctx) {
    var up = true

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val d = ctx.resources.displayMetrics.density

    init {
        setBackgroundColor(Theme.cur.panel)
        isClickable = true
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val w = 7 * d
        val h = 3 * d
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.8f * d
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = Theme.cur.ink
        paint.alpha = 150
        path.reset()
        if (up) {
            path.moveTo(cx - w, cy + h)
            path.lineTo(cx, cy - h)
            path.lineTo(cx + w, cy + h)
        } else {
            path.moveTo(cx - w, cy - h)
            path.lineTo(cx, cy + h)
            path.lineTo(cx + w, cy - h)
        }
        c.drawPath(path, paint)
    }
}
