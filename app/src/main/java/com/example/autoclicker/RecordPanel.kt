package com.example.autoclicker

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.math.hypot

// Маленькая панель записи: перетащить, старт/стоп, закрыть
class RecordPanel(private val c: Context) {
    private val wm = c.getSystemService(WindowManager::class.java)
    private val ui = Handler(Looper.getMainLooper())
    private var root: LinearLayout? = null
    private var toggle: IconButton? = null

    @Volatile
    private var worker: Thread? = null

    @Volatile
    private var stopAsked = false

    // нажатия на саму панель: в запись они не попадают
    private class Press(val t: Long, val x: Float, val y: Float)
    private val presses = java.util.Collections.synchronizedList(ArrayList<Press>())

    private fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
    private fun toast(s: String) = ui.post { Toast.makeText(c, s, Toast.LENGTH_LONG).show() }

    fun show() {
        if (root != null) return
        val bar = object : LinearLayout(c) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                    presses.add(Press(ev.eventTime, ev.rawX, ev.rawY))
                }
                return super.dispatchTouchEvent(ev)
            }
        }
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#B3E5FC"))
        bg.cornerRadius = dp(26).toFloat()
        bar.background = bg
        bar.setPadding(dp(4), dp(4), dp(4), dp(4))
        bar.gravity = Gravity.CENTER_VERTICAL

        val grip = IconButton(c, IconButton.GRIP)
        val start = IconButton(c, IconButton.PLAY)
        val close = IconButton(c, IconButton.CLOSE)
        for (v in listOf(grip, start, close)) {
            val p = LinearLayout.LayoutParams(-2, -2)
            p.setMargins(dp(2), dp(2), dp(2), dp(2))
            bar.addView(v, p)
        }
        toggle = start

        val lp = WindowManager.LayoutParams(
            -2, -2,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = dp(16)
        lp.y = dp(120)

        var sx = 0
        var sy = 0
        var tx = 0f
        var ty = 0f
        grip.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = lp.x
                    sy = lp.y
                    tx = e.rawX
                    ty = e.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    val size = wm.maximumWindowMetrics.bounds
                    lp.x = (sx + (e.rawX - tx).toInt()).coerceIn(0, maxOf(0, size.width() - bar.width))
                    lp.y = (sy + (e.rawY - ty).toInt()).coerceIn(0, maxOf(0, size.height() - bar.height))
                    wm.updateViewLayout(bar, lp)
                }
            }
            true
        }
        start.setOnClickListener { if (worker == null) record() else stopAsked = true }
        close.setOnClickListener { close() }

        wm.addView(bar, lp)
        root = bar
    }

    fun close() {
        stopAsked = true // идущая запись остановится и сохранится
        val v = root ?: return
        root = null
        toggle = null
        try {
            wm.removeView(v)
        } catch (e: Exception) {
        }
    }

    private fun icon(recording: Boolean) = ui.post {
        val b = toggle ?: return@post
        b.kind = if (recording) IconButton.STOP else IconButton.PLAY
        b.bgColor = Color.parseColor(if (recording) "#EF5350" else "#81D4FA")
        b.ink = Color.parseColor(if (recording) "#FFFFFF" else "#01579B")
        b.invalidate()
    }

    private fun record() {
        stopAsked = false
        presses.clear()
        val t = Thread {
            val strokes = ArrayList<Recording.Stroke>()
            val open = HashMap<Int, Recording.Stroke>()
            try {
                val t0 = ShizukuMode.recordStart(c)
                icon(true)
                Signals.vibrate(c, 60)
                var last = false
                while (true) {
                    val data = ShizukuMode.recordRead()
                    val screen = ShizukuMode.unmapper(c)
                    var i = 0
                    while (i + 5 <= data.size) {
                        val time = data[i]
                        val slot = data[i + 1]
                        val kind = data[i + 2]
                        val (x, y) = screen(data[i + 3] / 1000000f, data[i + 4] / 1000000f)
                        i += 5
                        if (kind == 0) {
                            open[slot] = Recording.Stroke(arrayListOf(Recording.Point(time, x, y)))
                            continue
                        }
                        val s = open[slot] ?: continue
                        s.add(time, x, y)
                        if (kind == 2) {
                            open.remove(slot)
                            if (!onPanel(s, t0)) strokes.add(s)
                        }
                    }
                    if (data.isNotEmpty()) continue
                    if (last) break
                    if (stopAsked) {
                        Thread.sleep(150) // дочитываем последние события
                        last = true
                    } else {
                        Thread.sleep(100)
                    }
                }
            } catch (e: Exception) {
                toast("Запись прервана: ${e.message}")
            } finally {
                ShizukuMode.recordStop()
                // пальцы, ещё не поднятые к моменту остановки
                strokes.addAll(open.values)
                save(strokes)
                worker = null
                icon(false)
            }
        }
        worker = t
        t.start()
    }

    private fun onPanel(s: Recording.Stroke, t0: Long): Boolean {
        val f = s.points.first()
        return synchronized(presses) {
            presses.any { Math.abs(it.t - (t0 + f.t)) < 250 && hypot(it.x - f.x, it.y - f.y) < dp(30) }
        }
    }

    private fun save(strokes: List<Recording.Stroke>) {
        if (strokes.isEmpty()) {
            toast("Запись пустая, скрипт не создан")
            return
        }
        val names = Store.names(c)
        var n = 1
        while ("Запись $n" in names) n++
        Store.save(c, "Запись $n", Recording.script(strokes))
        Store.addLog(c, "Записан скрипт «Запись $n»")
        toast("Сохранено: «Запись $n»")
    }
}
