package com.example.autoclicker

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager

object TouchPrefs {
    private fun p(c: Context) = c.getSharedPreferences("autoclicker", Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = p(c).getBoolean("touch_marks", false)

    fun set(c: Context, v: Boolean) {
        p(c).edit().putBoolean("touch_marks", v).apply()
    }
}

class TouchMarks(private val ctx: Context) {
    private val ui = Handler(Looper.getMainLooper())
    private val live = ArrayList<View>()

    @Volatile
    private var count = 0

    fun show(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        if (!TouchPrefs.enabled(ctx)) return
        count++
        ui.post { add(x1, y1, x2, y2, ms) }
    }

    // прячет кружки на время скриншота, чтобы они не попали в проверку цвета
    fun hideForShot() {
        if (count <= 0) return
        ui.post {
            for (v in live) v.visibility = View.INVISIBLE
        }
        Thread.sleep(70)
    }

    private fun add(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val d = ctx.resources.displayMetrics.density
        val size = (18 * d).toInt()
        val v = View(ctx)
        val g = GradientDrawable()
        g.shape = GradientDrawable.OVAL
        g.setColor(0x99FFFFFF.toInt())
        g.setStroke((1.5f * d).toInt(), 0x55000000)
        v.background = g
        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = x1 - size / 2
        lp.y = y1 - size / 2
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        try {
            wm.addView(v, lp)
        } catch (e: Exception) {
            count--
            return
        }
        live.add(v)

        val moves = x1 != x2 || y1 != y2
        if (moves) {
            val dur = ms.coerceIn(120L, 2000L)
            val a = ValueAnimator.ofFloat(0f, 1f)
            a.duration = dur
            a.addUpdateListener {
                val t = it.animatedValue as Float
                lp.x = (x1 + (x2 - x1) * t).toInt() - size / 2
                lp.y = (y1 + (y2 - y1) * t).toInt() - size / 2
                try {
                    wm.updateViewLayout(v, lp)
                } catch (e: Exception) {
                }
            }
            a.start()
            ui.postDelayed({ fade(wm, v) }, dur)
        } else {
            ui.postDelayed({ fade(wm, v) }, 120)
        }
    }

    private fun fade(wm: WindowManager, v: View) {
        v.animate().alpha(0f).setDuration(300).withEndAction {
            try {
                wm.removeView(v)
            } catch (e: Exception) {
            }
            live.remove(v)
            count--
        }.start()
    }
}
