package com.example.autoclicker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

object TouchPrefs {
    private fun p(c: Context) = c.getSharedPreferences("autoclicker", Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = p(c).getBoolean("touch_marks", false)

    fun set(c: Context, v: Boolean) {
        p(c).edit().putBoolean("touch_marks", v).apply()
    }
}

private const val FADE_MS = 300L
private const val MIN_LIFE_MS = 120L // столько кружок виден минимум после первой отрисовки
private const val GAP_MS = 50L // столько кружки успевают побыть на экране между скриншотами
private const val HIDE_MS = 45L // столько ждём, пока кружки уйдут с экрана перед скриншотом

// Все кружки рисуются на одном прозрачном слое во весь экран.
// Отдельное окно на каждый палец не успевало: Android плавно "догоняет" окна при сдвиге,
// поэтому свайпы и быстрые серии касаний было не видно.
class TouchMarks(private val ctx: Context) {
    private val ui = Handler(Looper.getMainLooper())
    private val d = ctx.resources.displayMetrics.density
    private val wm get() = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    // всё ниже меняется только в главном потоке
    private val live = ArrayList<Dot>()
    private var layer: Layer? = null
    private var hidden = 0

    private val count = AtomicInteger()

    @Volatile
    private var shownAt = 0L // когда кружки последний раз появились

    @Volatile
    private var goneAt = 0L // когда исчез последний кружок

    // Кружок одного пальца: живёт, пока палец на экране
    inner class Dot {
        private var x = 0f
        private var y = 0f
        private var fromX = 0f
        private var fromY = 0f
        private var glideAt = 0L
        private var glideMs = 0L
        private var upAt = Long.MAX_VALUE
        private var drawnAt = 0L

        fun start(px: Int, py: Int) {
            x = px.toFloat()
            y = py.toFloat()
            if (!attach()) {
                count.decrementAndGet()
                return
            }
            live.add(this)
            shownAt = SystemClock.uptimeMillis()
            layer?.invalidate()
        }

        fun move(px: Int, py: Int) {
            ui.post {
                glideMs = 0L
                x = px.toFloat()
                y = py.toFloat()
                layer?.invalidate()
            }
        }

        // плавно доехать за ms (когда положение по шагам неизвестно)
        fun glide(px: Int, py: Int, ms: Long) {
            ui.post {
                val now = SystemClock.uptimeMillis()
                val cx = currentX(now)
                val cy = currentY(now)
                fromX = cx
                fromY = cy
                x = px.toFloat()
                y = py.toFloat()
                glideAt = now
                glideMs = ms
                layer?.invalidate()
            }
        }

        fun up(delay: Long = 0) {
            ui.post {
                upAt = SystemClock.uptimeMillis() + delay
                layer?.invalidate()
            }
        }

        private fun part(now: Long): Float =
            if (glideMs <= 0L) 1f else ((now - glideAt).toFloat() / glideMs).coerceIn(0f, 1f)

        private fun currentX(now: Long) = if (glideMs <= 0L) x else fromX + (x - fromX) * part(now)

        private fun currentY(now: Long) = if (glideMs <= 0L) y else fromY + (y - fromY) * part(now)

        // false = кружок отжил своё
        fun draw(c: Canvas, fill: Paint, line: Paint, dx: Int, dy: Int, now: Long): Boolean {
            if (drawnAt == 0L) drawnAt = now
            var alpha = 1f
            if (upAt != Long.MAX_VALUE) {
                // даже очень быстрое касание сначала показываем, потом гасим
                val fadeFrom = maxOf(upAt, drawnAt + MIN_LIFE_MS)
                if (now > fadeFrom) alpha = 1f - (now - fadeFrom).toFloat() / FADE_MS
            }
            if (alpha <= 0f) return false
            val cx = currentX(now) - dx
            val cy = currentY(now) - dy
            val r = 9f * d
            fill.alpha = (0x99 * alpha).toInt()
            line.alpha = (0x55 * alpha).toInt()
            c.drawCircle(cx, cy, r, fill)
            c.drawCircle(cx, cy, r, line)
            return true
        }
    }

    private inner class Layer(c: Context) : View(c) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt() }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x55000000
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * d
        }
        private val at = IntArray(2)

        override fun onDraw(canvas: Canvas) {
            if (hidden > 0) return // идёт скриншот: слой пустой
            getLocationOnScreen(at)
            val now = SystemClock.uptimeMillis()
            val it = live.iterator()
            while (it.hasNext()) {
                if (!it.next().draw(canvas, fill, line, at[0], at[1], now)) {
                    it.remove()
                    count.decrementAndGet()
                    goneAt = now
                }
            }
            if (live.isNotEmpty()) {
                postInvalidateOnAnimation()
            } else {
                ui.removeCallbacks(idle)
                ui.postDelayed(idle, 1000) // рисовать нечего: скоро уберём слой
            }
        }
    }

    private val idle = Runnable { if (live.isEmpty()) detach() }

    private fun detach() {
        val v = layer ?: return
        layer = null
        try {
            wm.removeView(v)
        } catch (e: Exception) {
        }
    }

    private fun attach(): Boolean {
        if (layer != null) return true
        val v = Layer(ctx)
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        p.fitInsetsTypes = 0
        p.windowAnimations = 0
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        return try {
            wm.addView(v, p)
            layer = v
            true
        } catch (e: Exception) {
            false
        }
    }

    fun down(x: Int, y: Int): Dot? {
        if (!TouchPrefs.enabled(ctx)) return null
        count.incrementAndGet()
        val dot = Dot()
        ui.post { dot.start(x, y) }
        return dot
    }

    // обычный клик или свайп: кружок сам проедет путь и исчезнет
    fun show(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        val dot = down(x1, y1) ?: return
        val moves = x1 != x2 || y1 != y2
        if (moves) dot.glide(x2, y2, maxOf(1L, ms))
        dot.up(maxOf(MIN_LIFE_MS, ms))
    }

    // убрать кружки перед скриншотом; после него обязательно showAfterShot()
    fun hideForShot(): Boolean {
        val busy = count.get() > 0
        // при частых скриншотах даём кружкам мелькнуть, иначе их не видно вовсе
        if (busy) {
            val rest = shownAt + GAP_MS - SystemClock.uptimeMillis()
            if (rest > 0) Thread.sleep(minOf(rest, GAP_MS))
        }
        val wait = busy || SystemClock.uptimeMillis() - goneAt < 100
        val done = CountDownLatch(1)
        ui.post {
            hidden++
            layer?.invalidate()
            done.countDown()
        }
        if (wait) {
            try {
                done.await(500, TimeUnit.MILLISECONDS)
                Thread.sleep(HIDE_MS)
            } catch (e: InterruptedException) {
                showAfterShot() // остановили во время ожидания: не оставляем кружки скрытыми
                throw e
            }
        }
        return wait
    }

    fun showAfterShot() {
        ui.post {
            if (hidden > 0) hidden--
            if (hidden == 0 && live.isNotEmpty()) {
                shownAt = SystemClock.uptimeMillis()
                layer?.invalidate()
            }
        }
    }

    fun clear() {
        ui.post {
            count.addAndGet(-live.size)
            live.clear()
            goneAt = SystemClock.uptimeMillis()
            detach()
        }
    }
}
