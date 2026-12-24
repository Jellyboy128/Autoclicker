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
import android.view.animation.LinearInterpolator

object TouchPrefs {
    private fun p(c: Context) = c.getSharedPreferences("autoclicker", Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = p(c).getBoolean("touch_marks", false)

    fun set(c: Context, v: Boolean) {
        p(c).edit().putBoolean("touch_marks", v).apply()
    }
}

class TouchMarks(private val ctx: Context) {
    private val ui = Handler(Looper.getMainLooper())
    private val live = ArrayList<Dot>() // только в главном потоке
    private var hidden = 0

    @Volatile
    private var count = 0

    // Кружок одного пальца: живёт, пока палец на экране
    inner class Dot {
        private var view: View? = null
        private var lp: WindowManager.LayoutParams? = null
        private var anim: ValueAnimator? = null
        private var x = 0
        private var y = 0
        private val d = ctx.resources.displayMetrics.density
        private val size = (18 * d).toInt()
        private val wm get() = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        fun add(px: Int, py: Int) {
            val v = View(ctx)
            val g = GradientDrawable()
            g.shape = GradientDrawable.OVAL
            g.setColor(0x99FFFFFF.toInt())
            g.setStroke((1.5f * d).toInt(), 0x55000000)
            v.background = g
            val p = WindowManager.LayoutParams(
                size,
                size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            p.gravity = Gravity.TOP or Gravity.START
            p.x = px - size / 2
            p.y = py - size / 2
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            x = px
            y = py
            if (hidden > 0) v.visibility = View.INVISIBLE
            try {
                wm.addView(v, p)
            } catch (e: Exception) {
                count--
                return
            }
            view = v
            lp = p
            live.add(this)
        }

        private fun place(px: Int, py: Int) {
            val v = view ?: return
            val p = lp ?: return
            x = px
            y = py
            p.x = px - size / 2
            p.y = py - size / 2
            try {
                wm.updateViewLayout(v, p)
            } catch (e: Exception) {
            }
        }

        fun move(px: Int, py: Int) {
            ui.post { place(px, py) }
        }

        // плавно доехать за ms (когда положение по шагам неизвестно)
        fun glide(px: Int, py: Int, ms: Long) {
            ui.post {
                anim?.cancel()
                val fx = x
                val fy = y
                val a = ValueAnimator.ofFloat(0f, 1f)
                a.duration = ms
                a.interpolator = LinearInterpolator()
                a.addUpdateListener {
                    val t = it.animatedValue as Float
                    place((fx + (px - fx) * t).toInt(), (fy + (py - fy) * t).toInt())
                }
                anim = a
                a.start()
            }
        }

        fun up(delay: Long = 0) {
            ui.postDelayed({
                view?.animate()?.alpha(0f)?.setDuration(300)?.withEndAction { remove() }?.start()
            }, delay)
        }

        fun remove() {
            anim?.cancel()
            val v = view ?: return
            view = null
            try {
                wm.removeView(v)
            } catch (e: Exception) {
            }
            live.remove(this)
            count--
        }

        fun visible(on: Boolean) {
            view?.visibility = if (on) View.VISIBLE else View.INVISIBLE
        }
    }

    fun down(x: Int, y: Int): Dot? {
        if (!TouchPrefs.enabled(ctx)) return null
        count++
        val dot = Dot()
        ui.post { dot.add(x, y) }
        return dot
    }

    // обычный клик или свайп: кружок сам проедет путь и исчезнет
    fun show(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        val dot = down(x1, y1) ?: return
        val moves = x1 != x2 || y1 != y2
        if (moves) dot.glide(x2, y2, maxOf(1L, ms))
        dot.up(maxOf(120L, ms))
    }

    // мгновенно убрать кружки перед скриншотом; после него обязательно showAfterShot()
    fun hideForShot(): Boolean {
        val wait = count > 0
        ui.post {
            hidden++
            for (d in live) d.visible(false)
        }
        if (wait) Thread.sleep(50)
        return wait
    }

    fun showAfterShot() {
        ui.post {
            if (hidden > 0) hidden--
            if (hidden == 0) for (d in live) d.visible(true)
        }
    }

    fun clear() {
        ui.post { for (d in ArrayList(live)) d.remove() }
    }
}
