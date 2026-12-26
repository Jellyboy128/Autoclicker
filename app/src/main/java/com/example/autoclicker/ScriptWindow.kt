package com.example.autoclicker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// Один элемент окна. kind: button, slider, select, text, logbox
class WItem(
    val kind: String,
    val label: String = "",
    val name: String = "",
    val nums: IntArray = IntArray(0),
    val extra: List<String> = emptyList(),
    val tap: Boolean = false,
    val line: Int = 0
)

class WindowSpec(val title: String, val bubble: String) {
    var width = 600
    var height = 800
    var size = 3
    var form = 1
    var picture = ""
    var columns = 1
    val items = ArrayList<WItem>()
}

// Плавающий значок и окно из команды window(). Живёт только пока работает скрипт.
// Здесь нарочно нет импорта android.graphics.Color, чтобы окно красилось по теме.
class ScriptWindow(
    private val ctx: Context,
    private val spec: WindowSpec,
    private val script: String,
    private val values: Interpreter,
    private val warn: (String) -> Unit
) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val ui = Handler(Looper.getMainLooper())
    private val d = ctx.resources.displayMetrics.density
    private val prefs = ctx.getSharedPreferences("autoclicker_windows", Context.MODE_PRIVATE)
    private val updaters = ArrayList<() -> Unit>()
    private var bubble: View? = null
    private var window: View? = null

    @Volatile
    private var rects: List<Rect> = emptyList()

    private fun dp(v: Int) = (v * d).toInt()
    private val ink get() = Color.parseColor("#01579B")

    private val tick = object : Runnable {
        override fun run() {
            if (window?.visibility == View.VISIBLE) updaters.forEach { it() }
            rects = listOfNotNull(bubble, window).filter { it.visibility == View.VISIBLE }.map {
                val at = IntArray(2)
                it.getLocationOnScreen(at)
                Rect(at[0], at[1], at[0] + it.width, at[1] + it.height)
            }
            ui.postDelayed(this, 150)
        }
    }

    // попадает ли клик скрипта в значок или открытое окно (зовётся из потока скрипта)
    fun covers(x: Int, y: Int) = rects.any { it.contains(x, y) }

    fun show() {
        val dm = ctx.resources.displayMetrics
        val w = spec.width.coerceIn(dp(100), dm.widthPixels)
        val h = spec.height.coerceIn(dp(80), dm.heightPixels)
        val side = dp(42) // как кнопка плавающей панели

        val win = buildWindow()
        val winLp = params(w, h, "w", (dm.widthPixels - w) / 2, (dm.heightPixels - h) / 2)
        win.visibility = View.GONE
        wm.addView(win, winLp)
        window = win
        drag(win.getChildAt(0), win, winLp, "w", null)

        val icon = Bubble(picture())
        val iconLp = params(side, side, "b", dp(8), dm.heightPixels / 2)
        wm.addView(icon, iconLp)
        bubble = icon
        drag(icon, icon, iconLp, "b") {
            win.visibility = if (win.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            updaters.forEach { it() }
        }
        tick.run()
    }

    fun close() {
        ui.removeCallbacks(tick)
        for (v in listOfNotNull(window, bubble)) {
            try {
                wm.removeView(v)
            } catch (e: Exception) {
            }
        }
        window = null
        bubble = null
        rects = emptyList()
    }

    private fun picture(): Bitmap? {
        if (spec.form != 5) return null
        val bmp = try {
            ImageStore.load(ctx, script, spec.picture) ?: ImageStore.load(ctx, ImageStore.INBOX, spec.picture)
        } catch (e: Exception) {
            null
        }
        if (bmp == null) warn("Картинка «${spec.picture}» для значка не найдена, показан круг")
        return bmp
    }

    private fun params(w: Int, h: Int, key: String, x: Int, y: Int): WindowManager.LayoutParams {
        val lp = WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.gravity = Gravity.TOP or Gravity.START
        val dm = ctx.resources.displayMetrics
        lp.x = prefs.getInt("$script/$key/x", x).coerceIn(0, maxOf(0, dm.widthPixels - w))
        lp.y = prefs.getInt("$script/$key/y", y).coerceIn(0, maxOf(0, dm.heightPixels - h))
        return lp
    }

    private fun drag(handle: View, root: View, lp: WindowManager.LayoutParams, key: String, onTap: (() -> Unit)?) {
        var sx = 0
        var sy = 0
        var tx = 0f
        var ty = 0f
        var moved = false
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = lp.x
                    sy = lp.y
                    tx = e.rawX
                    ty = e.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt()
                    val dy = (e.rawY - ty).toInt()
                    if (moved || abs(dx) > slop || abs(dy) > slop) {
                        moved = true
                        val dm = ctx.resources.displayMetrics
                        lp.x = (sx + dx).coerceIn(0, maxOf(0, dm.widthPixels - root.width))
                        lp.y = (sy + dy).coerceIn(0, maxOf(0, dm.heightPixels - root.height))
                        wm.updateViewLayout(root, lp)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        prefs.edit().putInt("$script/$key/x", lp.x).putInt("$script/$key/y", lp.y).apply()
                    } else {
                        onTap?.invoke()
                    }
                }
            }
            true
        }
    }

    private fun box(color: String, radius: Int, stroke: String? = null): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(Color.parseColor(color))
        g.cornerRadius = dp(radius).toFloat()
        if (stroke != null) g.setStroke(dp(1), Color.parseColor(stroke))
        return g
    }

    private fun label(text: String, sp: Float): TextView {
        val t = TextView(ctx)
        t.text = text
        t.setTextColor(ink)
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp)
        t.gravity = Gravity.CENTER
        t.maxLines = 1
        t.ellipsize = TextUtils.TruncateAt.END
        return t
    }

    // длинный текст уменьшается, чтобы влезть
    private fun shrink(t: TextView, max: Int) {
        t.setAutoSizeTextTypeUniformWithConfiguration(7, max, 1, TypedValue.COMPLEX_UNIT_DIP)
    }

    private fun buildWindow(): LinearLayout {
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.background = box("#E1F5FE", 14, "#81D4FA")
        root.clipToOutline = true

        val title = label(spec.title, 15f)
        title.setBackgroundColor(Color.parseColor("#B3E5FC"))
        title.setPadding(dp(8), 0, dp(8), 0)
        shrink(title, 15)
        root.addView(title, LinearLayout.LayoutParams(-1, dp(32)))

        val list = LinearLayout(ctx)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(4), dp(4), dp(4), dp(4))
        val scroll = ScrollView(ctx)
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val tall = dp(24 + spec.size * 8) // 32, 40, 48, 56, 64
        val text = 10f + spec.size * 1.5f
        var row: LinearLayout? = null

        fun full(v: View, height: Int) {
            row = null
            val p = LinearLayout.LayoutParams(-1, height)
            p.setMargins(dp(2), dp(2), dp(2), dp(2))
            list.addView(v, p)
        }

        fun cell(v: View) {
            var r = row
            if (r == null || r.childCount >= spec.columns) {
                r = LinearLayout(ctx)
                list.addView(r, LinearLayout.LayoutParams(-1, -2))
                row = r
            }
            val p = LinearLayout.LayoutParams(0, tall, 1f)
            p.setMargins(dp(2), dp(2), dp(2), dp(2))
            r.addView(v, p)
        }

        // неполный ряд добиваем пустыми местами, чтобы кнопки были одной ширины
        fun pad() {
            val r = row ?: return
            while (r.childCount < spec.columns) {
                val p = LinearLayout.LayoutParams(0, 1, 1f)
                p.setMargins(dp(2), 0, dp(2), 0)
                r.addView(View(ctx), p)
            }
        }

        for (item in spec.items) {
            if (item.kind != "button" && item.kind != "select") pad()
            when (item.kind) {
                "button" -> cell(button(item, text))
                "select" -> cell(select(item, text))
                "slider" -> full(slider(item, text), ViewGroup.LayoutParams.WRAP_CONTENT)
                "text" -> full(caption(item, text), ViewGroup.LayoutParams.WRAP_CONTENT)
                "logbox" -> full(logbox(item.nums[0], item.nums[1]), item.nums[1])
            }
        }
        pad()
        return root
    }

    private fun button(item: WItem, sp: Float): View {
        val t = label((if (item.tap) "☝ " else "✓ ") + item.label, sp)
        t.setPadding(dp(4), 0, dp(4), 0)
        shrink(t, sp.toInt())
        var shown: Boolean? = null
        fun paint(on: Boolean) {
            if (shown == on) return
            shown = on
            t.background = box(if (on) "#0288D1" else "#81D4FA", 10)
            t.setTextColor(if (on) Color.WHITE else ink)
        }
        paint(!item.tap && values.uiGet(item.name) != 0)
        if (!item.tap) updaters.add { paint(values.uiGet(item.name) != 0) }
        t.setOnClickListener {
            if (item.tap) {
                values.uiSet(item.name, 1)
                t.alpha = 0.5f
                t.animate().alpha(1f).setDuration(250).start()
            } else {
                val on = values.uiGet(item.name) == 0
                values.uiSet(item.name, if (on) 1 else 0)
                paint(on)
            }
        }
        return t
    }

    private fun select(item: WItem, sp: Float): View {
        val t = label("", sp)
        t.setPadding(dp(4), 0, dp(4), 0)
        t.background = box("#81D4FA", 10)
        shrink(t, sp.toInt())
        fun paint() {
            val v = item.extra.getOrNull(values.uiGet(item.name) - 1) ?: "?"
            val s = "${item.label}: $v ▾"
            if (t.text.toString() != s) t.text = s
        }
        paint()
        updaters.add { paint() }
        t.setOnClickListener {
            val now = values.uiGet(item.name)
            values.uiSet(item.name, if (now >= 1 && now < item.extra.size) now + 1 else 1)
            paint()
        }
        return t
    }

    private fun caption(item: WItem, sp: Float): View {
        val t = label("", sp)
        t.maxLines = 3
        fun paint() {
            val s = (listOf(item.label) + item.extra.map {
                if (it.startsWith("\"")) it.substring(1) else values.uiShow(it)
            }).joinToString(" ")
            if (t.text.toString() != s) t.text = s
        }
        paint()
        updaters.add { paint() }
        return t
    }

    private fun slider(item: WItem, sp: Float): View {
        val min = item.nums[0]
        val max = item.nums[1]
        val frame = LinearLayout(ctx)
        frame.orientation = LinearLayout.VERTICAL
        frame.background = box("#E1F5FE", 10, "#0288D1")
        frame.setPadding(dp(8), dp(4), dp(8), dp(4))

        val head = label("", sp)
        frame.addView(head, LinearLayout.LayoutParams(-1, -2))

        val line = LinearLayout(ctx)
        line.gravity = Gravity.CENTER_VERTICAL
        val bar = SeekBar(ctx)
        bar.min = min
        bar.max = max
        bar.progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#0288D1"))
        bar.thumbTintList = bar.progressTintList
        line.addView(label(min.toString(), 11f))
        line.addView(bar, LinearLayout.LayoutParams(0, dp(16 + spec.size * 4), 1f))
        line.addView(label(max.toString(), 11f))
        frame.addView(line, LinearLayout.LayoutParams(-1, -2))

        var held = false
        fun paint() {
            val v = values.uiGet(item.name)
            val s = "${item.label}: $v"
            if (head.text.toString() != s) head.text = s
            if (!held && bar.progress != v.coerceIn(min, max)) bar.progress = v.coerceIn(min, max)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) {
                    values.uiSet(item.name, p)
                    paint()
                }
            }
            override fun onStartTrackingTouch(s: SeekBar) { held = true }
            override fun onStopTrackingTouch(s: SeekBar) { held = false }
        })
        paint()
        updaters.add { paint() }
        return frame
    }

    private fun logbox(w: Int, h: Int): View {
        val t = TextView(ctx)
        t.setBackgroundColor(Color.WHITE)
        t.setTextColor(Color.BLACK)
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10f)
        t.includeFontPadding = false
        t.gravity = Gravity.BOTTOM
        t.setHorizontallyScrolling(true)
        val lines = maxOf(1, h / maxOf(1, t.lineHeight))
        fun paint() {
            val s = Store.log(ctx).trimEnd().split('\n').takeLast(lines).joinToString("\n")
            if (t.text.toString() != s) t.text = s
        }
        paint()
        updaters.add { paint() }
        val holder = FrameLayout(ctx)
        holder.addView(t, FrameLayout.LayoutParams(w, h, Gravity.CENTER_HORIZONTAL))
        return holder
    }

    private inner class Bubble(private val bmp: Bitmap?) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        override fun onDraw(c: Canvas) {
            val s = width.toFloat()
            if (bmp != null) {
                val k = s / maxOf(bmp.width, bmp.height)
                val w = bmp.width * k
                val h = bmp.height * k
                c.drawBitmap(bmp, null, RectF((s - w) / 2, (s - h) / 2, (s + w) / 2, (s + h) / 2), p)
            } else {
                p.color = Color.parseColor("#81D4FA")
                when (spec.form) {
                    2 -> c.drawRoundRect(RectF(0f, 0f, s, s), s / 8, s / 8, p)
                    3 -> c.drawPath(Path().apply {
                        moveTo(s / 2, 0f); lineTo(s, s * 0.9f); lineTo(0f, s * 0.9f); close()
                    }, p)
                    4 -> c.drawPath(Path().apply {
                        for (i in 0..5) {
                            val a = Math.PI / 3 * i
                            val x = s / 2 + s / 2 * cos(a).toFloat()
                            val y = s / 2 + s / 2 * sin(a).toFloat()
                            if (i == 0) moveTo(x, y) else lineTo(x, y)
                        }
                        close()
                    }, p)
                    else -> c.drawCircle(s / 2, s / 2, s / 2, p)
                }
            }
            if (spec.bubble.isEmpty()) return
            p.color = ink
            p.textAlign = Paint.Align.CENTER
            p.textSize = 14 * d
            val room = s * if (spec.form == 3) 0.55f else 0.85f
            val wide = p.measureText(spec.bubble)
            if (wide > room) p.textSize = p.textSize * room / wide
            val mid = s * if (spec.form == 3 && bmp == null) 0.65f else 0.5f
            c.drawText(spec.bubble, s / 2, mid - (p.ascent() + p.descent()) / 2, p)
        }
    }
}
