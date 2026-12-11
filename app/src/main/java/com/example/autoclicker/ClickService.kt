package com.example.autoclicker

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class ClickService : AccessibilityService(), Env {

    companion object {
        @Volatile
        var instance: ClickService? = null
    }

    private val ui = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var panel: View? = null
    private var toggleBtn: IconButton? = null
    private var picker: View? = null
    private var worker: Thread? = null
    private var lastShotAt = 0L
    private val marks by lazy { TouchMarks(this) }

    @Volatile
    private var running = false

    @Volatile
    private var pickerStarting = false

    @Volatile
    private var shotIntervalMs = 350L

    private val dimTask = Runnable {
        panel?.animate()?.alpha(0.35f)?.setDuration(400)?.start()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Theme.load(this)
        showPanel()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        stopScript()
        stopPicker()
        hidePanel()
        instance = null
        return super.onUnbind(intent)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun report(msg: String) {
        Store.addLog(this, msg)
        ui.post {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    // ---- плавающая панель ----

    private fun wake() {
        ui.removeCallbacks(dimTask)
        val p = panel ?: return
        p.animate().cancel()
        p.alpha = 1f
        ui.postDelayed(dimTask, 3000)
    }

    private fun updateToggle() {
        val b = toggleBtn ?: return
        if (running) {
            b.kind = IconButton.STOP
            b.bgColor = Color.parseColor("#EF5350")
            b.ink = Color.WHITE
        } else {
            b.kind = IconButton.PLAY
            b.bgColor = Color.parseColor("#81D4FA")
            b.ink = Color.parseColor("#01579B")
        }
        b.invalidate()
    }

    fun showPanel() {
        if (panel != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#B3E5FC"))
        bg.cornerRadius = dp(26).toFloat()

        val root = PanelLayout(this)
        root.orientation = LinearLayout.HORIZONTAL
        root.background = bg
        root.setPadding(dp(4), dp(4), dp(4), dp(4))
        root.gravity = Gravity.CENTER_VERTICAL
        root.onTouchStart = { wake() }

        val grip = IconButton(this, IconButton.GRIP)
        val toggle = IconButton(this, IconButton.PLAY)
        val pip = IconButton(this, IconButton.PIPETTE)
        val close = IconButton(this, IconButton.CLOSE)
        toggleBtn = toggle
        running = worker?.isAlive == true
        updateToggle()

        toggle.setOnClickListener {
            if (running) {
                toggle.performHapticFeedback(HapticFeedbackConstants.REJECT)
                stopScript()
            } else {
                startScript()
                if (running) toggle.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            }
        }
        pip.setOnClickListener { startPicker() }
        close.setOnClickListener {
            stopScript()
            stopPicker()
            hidePanel()
        }

        val mk = {
            val p = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            p.setMargins(dp(2), dp(2), dp(2), dp(2))
            p
        }
        for (v in listOf(grip, toggle, pip, close)) root.addView(v, mk())

        val dm = resources.displayMetrics
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = PanelPrefs.x(this, dp(16)).coerceIn(0, maxOf(0, dm.widthPixels - dp(60)))
        lp.y = PanelPrefs.y(this, dp(200)).coerceIn(0, maxOf(0, dm.heightPixels - dp(60)))

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        grip.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchX = e.rawX
                    touchY = e.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (e.rawX - touchX).toInt()
                    lp.y = startY + (e.rawY - touchY).toInt()
                    wm.updateViewLayout(root, lp)
                }
                MotionEvent.ACTION_UP -> {
                    PanelPrefs.save(this, lp.x, lp.y)
                }
            }
            true
        }

        wm.addView(root, lp)
        panel = root
        wake()
    }

    fun hidePanel() {
        ui.removeCallbacks(dimTask)
        toggleBtn = null
        val p = panel ?: return
        try {
            windowManager?.removeView(p)
        } catch (e: Exception) {
        }
        panel = null
    }

    // ---- пипетка: заморозка экрана, лупа, точки и области ----

    private fun makeButton(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.minWidth = 0
        b.minHeight = 0
        b.minimumWidth = 0
        b.minimumHeight = 0
        b.setPadding(dp(12), dp(6), dp(12), dp(6))
        b.setBackgroundColor(Color.parseColor("#81D4FA"))
        b.setTextColor(Color.parseColor("#01579B"))
        b.setOnClickListener { onClick() }
        return b
    }

    fun startPicker() {
        if (picker != null || pickerStarting) return
        pickerStarting = true
        panel?.visibility = View.INVISIBLE
        ui.postDelayed({
            Thread {
                val bmp = try {
                    screenshot()
                } catch (e: Exception) {
                    null
                }
                ui.post {
                    pickerStarting = false
                    if (bmp == null) {
                        panel?.visibility = View.VISIBLE
                        report("Не удалось заморозить экран (защищённый экран или частые запросы)")
                    } else {
                        showPicker(bmp)
                    }
                }
            }.start()
        }, 250)
    }

    private fun showPicker(bmp: Bitmap) {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val dark = Color.parseColor("#01579B")

        val frame = FrameLayout(this)
        val pv = PickerView(this, bmp)
        frame.addView(
            pv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        pv.onChange = {
            val t = pv.text()
            if (t.isNotEmpty()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("points", t))
            }
        }

        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#B3E5FC"))
        bg.cornerRadius = dp(16).toFloat()

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.VERTICAL
        bar.background = bg
        bar.setPadding(dp(8), dp(8), dp(8), dp(8))
        bar.isClickable = true

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL

        val bPoint = makeButton("Точка") {}
        val bArea = makeButton("Область") {}
        val bUndo = makeButton("↶") {}
        val bDone = makeButton("Готово") {}

        val hint = TextView(this)
        hint.setTextColor(dark)
        hint.textSize = 12f
        hint.setPadding(dp(4), dp(6), dp(4), 0)

        fun paintMode(m: Int) {
            bPoint.setBackgroundColor(if (m == 0) Color.parseColor("#0288D1") else Color.parseColor("#81D4FA"))
            bPoint.setTextColor(if (m == 0) Color.WHITE else dark)
            bArea.setBackgroundColor(if (m == 1) Color.parseColor("#0288D1") else Color.parseColor("#81D4FA"))
            bArea.setTextColor(if (m == 1) Color.WHITE else dark)
            hint.text = if (m == 0) {
                "Ведите палец по лупе и отпустите: точка готова"
            } else {
                "Область: отметьте два угла подряд"
            }
        }
        paintMode(0)

        bPoint.setOnClickListener {
            pv.setMode(0)
            paintMode(0)
        }
        bArea.setOnClickListener {
            pv.setMode(1)
            paintMode(1)
        }
        bUndo.setOnClickListener { pv.undo() }
        bDone.setOnClickListener {
            val t = pv.text()
            if (t.isNotEmpty()) {
                Store.addLog(this, t)
                Toast.makeText(this, "Скопировано, вставьте в скрипт", Toast.LENGTH_SHORT).show()
            }
            stopPicker()
        }

        for (b in listOf(bPoint, bArea, bUndo, bDone)) {
            val p = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            p.setMargins(dp(2), 0, dp(2), 0)
            row.addView(b, p)
        }
        bar.addView(row)
        bar.addView(hint)

        val barLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        )
        barLp.topMargin = dp(48)
        frame.addView(bar, barLp)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        wm.addView(frame, lp)
        picker = frame
    }

    fun stopPicker() {
        pickerStarting = false
        val p = picker
        if (p != null) {
            try {
                windowManager?.removeView(p)
            } catch (e: Exception) {
            }
            picker = null
        }
        panel?.visibility = View.VISIBLE
    }

    // ---- запуск скрипта ----

    fun startScript() {
        if (worker?.isAlive == true) return
        val name = Store.active(this)
        val text = Store.load(this, name)
        if (name.isEmpty() || text.isBlank()) {
            report("Нет активного скрипта: откройте приложение и сохраните скрипт")
            return
        }
        val prog = try {
            Parser(Lexer(text).lex()).parseProgram()
        } catch (e: ScriptError) {
            report("Ошибка, строка ${e.line}: ${e.message}")
            return
        }
        val loopAll = Store.loop(this)
        shotIntervalMs = 350L
        val t = Thread {
            try {
                val interp = Interpreter(this@ClickService)
                report("Старт: $name")
                do {
                    interp.runOnce(prog)
                } while (loopAll)
                report("Скрипт завершён")
            } catch (e: StopSignal) {
                report("Остановлено командой stop/break")
            } catch (e: InterruptedException) {
                report("Остановлено кнопкой")
            } catch (e: ScriptError) {
                report("Ошибка, строка ${e.line}: ${e.message}")
            } catch (e: Exception) {
                report("Сбой: ${e.message}")
            } finally {
                running = false
                ui.post { updateToggle() }
            }
        }
        worker = t
        running = true
        updateToggle()
        t.start()
    }

    fun stopScript() {
        worker?.interrupt()
        worker = null
    }

    // ---- действия для интерпретатора ----

    override fun click(x: Int, y: Int) {
        val path = Path()
        path.moveTo(x.toFloat(), y.toFloat())
        marks.show(x, y, x, y, 0)
        gesture(path, 50)
    }

    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        val path = Path()
        path.moveTo(x1.toFloat(), y1.toFloat())
        path.lineTo(x2.toFloat(), y2.toFloat())
        marks.show(x1, y1, x2, y2, ms)
        gesture(path, ms)
    }

    override fun sleep(ms: Long) {
        snapBmp = null
        if (ms > 0) Thread.sleep(ms)
    }

    override fun log(msg: String) {
        Store.addLog(this, msg)
    }

    override fun setShotRate(perSec: Int) {
        shotIntervalMs = maxOf(350L, 1000L / perSec)
    }

    override fun pixel(x: Int, y: Int): String {
        val b = frame()
        if (x < 0 || y < 0 || x >= b.width || y >= b.height) {
            throw ScriptError(0, "pixel($x, $y): точка вне экрана ${b.width}x${b.height}")
        }
        return String.format("#%06X", b.getPixel(x, y) and 0xFFFFFF)
    }

    override fun find(colors: List<String>, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): IntArray? {
        val targets = colors.map { Color.parseColor(it) }
        val b = frame()
        val l = maxOf(0, minOf(x1, x2))
        val t = maxOf(0, minOf(y1, y2))
        val r = minOf(b.width - 1, maxOf(x1, x2))
        val bt = minOf(b.height - 1, maxOf(y1, y2))
        if (r < l || bt < t) return null
        val w = r - l + 1
        val h = bt - t + 1
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, l, t, w, h)
        for (ci in targets.indices) {
            val tr = Color.red(targets[ci])
            val tg = Color.green(targets[ci])
            val tb = Color.blue(targets[ci])
            for (i in px.indices) {
                val p = px[i]
                if (abs(Color.red(p) - tr) <= tol &&
                    abs(Color.green(p) - tg) <= tol &&
                    abs(Color.blue(p) - tb) <= tol
                ) {
                    return intArrayOf(l + i % w, t + i / w, ci)
                }
            }
        }
        return null
    }

    override fun findAll(colors: List<String>, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): Array<IntArray?> {
        val targets = colors.map { Color.parseColor(it) }
        val res = arrayOfNulls<IntArray>(targets.size)
        val b = frame()
        val l = maxOf(0, minOf(x1, x2))
        val t = maxOf(0, minOf(y1, y2))
        val r = minOf(b.width - 1, maxOf(x1, x2))
        val bt = minOf(b.height - 1, maxOf(y1, y2))
        if (r < l || bt < t) return res
        val w = r - l + 1
        val h = bt - t + 1
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, l, t, w, h)
        var left = targets.size
        for (i in px.indices) {
            val p = px[i]
            val pr = Color.red(p)
            val pg = Color.green(p)
            val pb = Color.blue(p)
            for (ci in targets.indices) {
                if (res[ci] != null) continue
                val tc = targets[ci]
                if (abs(pr - Color.red(tc)) <= tol &&
                    abs(pg - Color.green(tc)) <= tol &&
                    abs(pb - Color.blue(tc)) <= tol
                ) {
                    res[ci] = intArrayOf(l + i % w, t + i / w)
                    left--
                }
            }
            if (left == 0) break
        }
        return res
    }

    @Volatile
    private var snapBmp: Bitmap? = null

    override fun snap() {
        snapBmp = null
        snapBmp = screenshot()
    }

    private fun frame(): Bitmap = snapBmp ?: screenshot()

    private fun screenshot(): Bitmap {
        marks.hideForShot()
        val wait = shotIntervalMs - (System.currentTimeMillis() - lastShotAt)
        if (wait > 0) Thread.sleep(wait)
        lastShotAt = System.currentTimeMillis()
        val latch = CountDownLatch(1)
        var result: Bitmap? = null
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                val hb = screenshot.hardwareBuffer
                val hw = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                result = hw?.copy(Bitmap.Config.ARGB_8888, false)
                hb.close()
                latch.countDown()
            }

            override fun onFailure(errorCode: Int) {
                latch.countDown()
            }
        })
        latch.await(3, TimeUnit.SECONDS)
        return result
            ?: throw ScriptError(0, "Не удалось сделать скриншот (экран защищён или слишком частые запросы)")
    }

    private fun gesture(path: Path, durationMs: Long) {
        snapBmp = null
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceAtLeast(1))
        val g = GestureDescription.Builder().addStroke(stroke).build()
        val latch = CountDownLatch(1)
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }, null)
        if (ok) latch.await(durationMs + 1000, TimeUnit.MILLISECONDS)
    }
}
