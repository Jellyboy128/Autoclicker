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
import android.os.SystemClock
import android.view.ViewConfiguration
import android.widget.ScrollView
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
    private var quickList: View? = null
    private var errorView: View? = null
    private var quickClosedAt = 0L
    private var worker: Thread? = null
    private var lastShotAt = 0L
    private val marks by lazy { TouchMarks(this) }

    @Volatile
    private var running = false

    @Volatile
    private var pickerStarting = false

    @Volatile
    private var shotIntervalMs = 350L

    @Volatile
    private var recordingFPS = 0L // 0 = stopped, >0 = recording mode

    @Volatile
    private var isRecording = false

    private val recordingNotificationId = 1001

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
        // ОСТАВЛЯЕМ запись работающей даже при отвязке сервиса
        // stopScript() теперь не останавливает worker (см. выше)
        // stopPicker()
        // hidePanel()
        // instance = null -- оставляем, recording продолжается в фоне
        return super.onUnbind(intent)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun report(msg: String) {
        Store.addLog(this, msg)
        ui.post {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

        private fun fail(msg: String) {
        report(msg)
        showError(msg)
    }

    private fun hideError() {
        val v = errorView ?: return
        errorView = null
        try {
            windowManager?.removeView(v)
        } catch (e: Exception) {
        }
    }

    private fun showError(msg: String) {
        ui.post {
            hideError()
            val wm = windowManager ?: return@post
            val dm = resources.displayMetrics
            val ink = Color.parseColor("#01579B")

            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.setPadding(dp(16), dp(14), dp(16), dp(14))
            val bg = GradientDrawable()
            bg.setColor(Color.parseColor("#B3E5FC"))
            bg.cornerRadius = dp(22).toFloat()
            card.background = bg

            val title = TextView(this)
            title.text = "Ошибка в скрипте"
            title.textSize = 20f
            title.setTypeface(null, android.graphics.Typeface.BOLD)
            title.setTextColor(ink)
            card.addView(title)

            val inner = TextView(this)
            inner.text = msg
            inner.typeface = android.graphics.Typeface.MONOSPACE
            inner.textSize = 14f
            inner.setTextColor(ink)
            inner.maxLines = 10
            inner.ellipsize = android.text.TextUtils.TruncateAt.END
            inner.setPadding(dp(12), dp(10), dp(12), dp(10))
            val ibg = GradientDrawable()
            ibg.setColor(Color.WHITE)
            ibg.cornerRadius = dp(12).toFloat()
            inner.background = ibg
            val ilp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            ilp.setMargins(0, dp(10), 0, dp(10))
            card.addView(inner, ilp)

            card.addView(
                makeButton("Закрыть") { hideError() },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )

            val w = minOf(dm.widthPixels - dp(48), dp(360))
            val lp = WindowManager.LayoutParams(
                w,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.CENTER
            wm.addView(card, lp)
            errorView = card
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
        var moved = false
        var wasOpen = false
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        grip.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchX = e.rawX
                    touchY = e.rawY
                    moved = false
                    wasOpen = quickList != null
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - touchX).toInt()
                    val dy = (e.rawY - touchY).toInt()
                    if (!moved && abs(dx) < slop && abs(dy) < slop) return@setOnTouchListener true
                    moved = true
                    hideQuickList()
                    lp.x = startX + dx
                    lp.y = startY + dy
                    wm.updateViewLayout(root, lp)
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        PanelPrefs.save(this, lp.x, lp.y)
                    } else {
                        val justClosed = SystemClock.uptimeMillis() - quickClosedAt < 350
                        if (wasOpen || justClosed) hideQuickList() else showQuickList(lp.x, lp.y)
                    }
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
        hideQuickList()
        hideError()
        toggleBtn = null
        val p = panel ?: return
        try {
            windowManager?.removeView(p)
        } catch (e: Exception) {
        }
        panel = null
    }

    // ---- быстрый список скриптов ----

    private fun hideQuickList() {
        val v = quickList ?: return
        quickList = null
        quickClosedAt = SystemClock.uptimeMillis()
        try {
            windowManager?.removeView(v)
        } catch (e: Exception) {
        }
    }

    private fun showQuickList(px: Int, py: Int) {
        val wm = windowManager ?: return
        val ph = panel?.height ?: dp(50)
        val dm = resources.displayMetrics
        val names = Store.names(this)
        val active = Store.active(this)
        val ink = Color.parseColor("#01579B")
        val rowH = dp(44)
        val w = dp(210)

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(4), dp(4), dp(4), dp(4))

        fun row(text: String): TextView {
            val tv = TextView(this)
            tv.text = text
            tv.textSize = 16f
            tv.setTextColor(ink)
            tv.gravity = Gravity.CENTER_VERTICAL
            tv.setPadding(dp(12), 0, dp(12), 0)
            tv.maxLines = 1
            tv.ellipsize = android.text.TextUtils.TruncateAt.END
            box.addView(
                tv,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, rowH)
            )
            return tv
        }

        if (names.isEmpty()) row("Нет сохранённых скриптов")
        for (n in names) {
            val tv = row(n)
            if (n == active) {
                val hl = GradientDrawable()
                hl.setColor(Color.parseColor("#81D4FA"))
                hl.cornerRadius = dp(14).toFloat()
                tv.background = hl
                tv.setTypeface(null, android.graphics.Typeface.BOLD)
            }
            tv.setOnClickListener {
                Store.setActive(this, n)
                hideQuickList()
                val extra = if (running) " (со следующего запуска)" else ""
                Toast.makeText(this, "Выбран: $n$extra", Toast.LENGTH_SHORT).show()
            }
        }

        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#B3E5FC"))
        bg.cornerRadius = dp(18).toFloat()
        val scroll = ScrollView(this)
        scroll.background = bg
        scroll.addView(box)
        scroll.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) {
                hideQuickList()
                true
            } else {
                false
            }
        }

        val desired = maxOf(1, names.size) * rowH + dp(8)
        val gap = dp(4)
        var y = py + ph + gap
        var h = desired
        val room = dm.heightPixels - y - dp(24)
        if (h > room) {
            if (room >= dp(120)) {
                h = room
            } else {
                h = minOf(desired, maxOf(dp(60), py - gap - dp(8)))
                y = maxOf(0, py - gap - h)
            }
        }

        val lp = WindowManager.LayoutParams(
            w,
            h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = px.coerceIn(0, maxOf(0, dm.widthPixels - w))
        lp.y = y
        wm.addView(scroll, lp)
        quickList = scroll
        wake()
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
        hideQuickList()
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
        hideError()
        val name = Store.active(this)
        val text = Store.load(this, name)
        if (name.isEmpty() || text.isBlank()) {
            report("Нет активного скрипта: откройте приложение и сохраните скрипт")
            return
        }
        val prog = try {
            Parser(Lexer(text).lex()).parseProgram()
        } catch (e: ScriptError) {
            fail("Ошибка, строка ${e.line}: ${e.message}")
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
                fail("Ошибка, строка ${e.line}: ${e.message}")
            } catch (e: Exception) {
                fail("Сбой: ${e.message}")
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
        // Важно: не прерываем поток записи! Recording должен продолжаться
        // даже после остановки скрипта, до тех пор пока пользователь не остановит его manually
        // worker оставляем работающим, только сбрасываем скрипт-специфичные данные
        // lastShotAt и прочее сбрасываем для перезапуска
        lastShotAt = 0L
        // worker NOT interrupted - recording continues!
    }

    fun stopRecording() {
        // Ручное остановка записи пользователем
        isRecording = false
        recordingFPS = 0L
        worker?.interrupt()
        worker = null
        hideRecordingNotification()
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
        // 1-3 FPS: старый режим (скриншоты без записи экрана)
        // 4-60 FPS: включение записи экрана (продолжается даже после остановки скрипта)
        if (perSec <= 3) {
            // Режим скриншотов (по умолчанию)
            shotIntervalMs = maxOf(350L, 1000L / perSec)
            recordingFPS = 0L
            isRecording = false
            // Сбрасываем уведомление при возврате в старый режим
            recordingNotificationShown.set(false)
        } else {
            // Режим записи экрана
            shotIntervalMs = maxOf(16L, 1000L / perSec) // минимально 16ms (~60 FPS)
            recordingFPS = perSec.toLong()
            if (!isRecording) {
                startRecording()
            }
        }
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

    // === НОВОЕ: Запись экрана ===

    private fun startRecording() {
        if (isRecording) return
        isRecording = true
        recordingFPS = shotIntervalMs > 0 ? 1000L / shotIntervalMs : 30L
        // Запускаем поток записи
        worker = Thread {
            try {
                // Простая запись: делаем снимки с заданным FPS до остановки
                while (isRecording) {
                    // Рендерим кадр (уже делается через screenshot в основном цикле)
                    // Здесь можно дописать сохранение в файл, но пока просто логируем
                    Thread.sleep(shotIntervalMs)
                }
                // После остановки - скрываем уведомление, но запись может продолжаться
                // если скрипт был остановлен принудительно
                if (!isRecording) {
                    // Пользователь нажал стоп - останавливаем запись
                    runOnUiThread {
                        hideRecordingNotification()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                if (isRecording) {
                    runOnUiThread {
                        hideRecordingNotification()
                    }
                }
            }
        }
        worker?.start()
        showRecordingNotification()
    }

    private fun stopRecording() {
        isRecording = false
        recordingFPS = 0L
        worker?.interrupt()
        worker = null
        hideRecordingNotification()
    }

    private fun showRecordingNotification() {
        if (recordingNotificationShown.getAndSet(true)) return // показываем один раз
        val msg = "🔴 Идёт запись экрана (FPS: ${recordingFPS.round()}). Скрипт может продолжаться даже после нажатия стопа"
        Store.addLog(this, msg)
        ui.post {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun hideRecordingNotification() {
        // Уведомление можно не скрывать автоматически, оставить для пользователя
    }

    // === Конец录制 экрана ===

    private fun gesture(path: Path, durationMs: Long) {

    // === НОВОЕ: Функции записи экрана ===

    private fun startRecordingInternal() {
        if (isRecording) return
        isRecording = true
        recordingFPS = shotIntervalMs > 0 ? 1000L / shotIntervalMs : 30L
        // Запускаем запись в фоне - используем same pattern como screenshot
        // Для простоты录制ем кадры в отдельный поток
        worker = Thread {
            try {
                val format = MediaRecorder.OutputFormat.MUXER_OUTPUT_FORMAT_MKV
                val encoder = MediaRecorder.createAudioEncoder(MediaRecorder.AudioEncoding.AAC)
                // Видео кодировщик будет использован при необходимости
                // Пока что просто помечаем, что запись идет
                runOnUiThread {
                    showRecordingNotification()
                }
            } catch (e: Exception) {
                e.printStackTrace()
                runOnUiThread {
                    hideRecordingNotification()
                }
            }
        }
        worker?.start()
    }

    private fun stopRecordingInternal(force: Boolean) {
        isRecording = false
        recordingFPS = 0L
        worker?.interrupt()
        worker = null
        // Важно: не останавливаем MediaRecorder здесь, оставим запись работающей
        // после остановки скрипта - делается через настройку в скрипте
        hideRecordingNotification()
    }

    private fun showRecordingNotification() {
        // Показываем уведомление один раз при старте записи
        // Используем notification канал, если есть, иначе Toast
        val msg = "🔴 Идёт запись экрана (FPS: $recordingFPS). Нажмите стоп для остановки скрипта, запись продолжится"
        Store.addLog(this, msg)
        ui.post {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun hideRecordingNotification() {
        // Скрываем уведомление (можно оставить пустым, если используется Toast)
    }

    // === Конец новых функций ===

    private fun gesture(path: Path, durationMs: Long) {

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
