package com.example.autoclicker

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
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
    private var pipBtn: View? = null
    private var gripBtn: View? = null
    private var closeBtn: View? = null
    private var stopHitAt = 0L
    private var picker: View? = null
    private var quickList: View? = null
    private var errorView: View? = null
    private var quickClosedAt = 0L
    private var lp0: WindowManager.LayoutParams? = null // позиция панели
    private var worker: Thread? = null
    private var lastShotAt = 0L

    @Volatile
    private var lastActionAt = 0L // конец последнего касания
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
        stopRecording()
        stopPicker()
        recorder?.close()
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
        // пока скрипт работает, доступны только Стоп и ✕
        val a = if (running) 0.35f else 1f
        pipBtn?.alpha = a
        gripBtn?.alpha = a
    }

    private var recorder: RecordPanel? = null

    // false, пока работает скрипт
    fun showRecorder(): Boolean {
        if (worker?.isAlive == true) return false
        closeAll()
        recorder?.close()
        recorder = RecordPanel(this).also { it.show() }
        return true
    }

    fun showPanel() {
        recorder?.close()
        recorder = null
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
        pipBtn = pip
        gripBtn = grip
        closeBtn = close
        running = worker?.isAlive == true
        updateToggle()

        toggle.setOnClickListener {
            hideQuickList()
            if (running) {
                toggle.performHapticFeedback(HapticFeedbackConstants.REJECT)
                stopScript()
            } else if (SystemClock.uptimeMillis() - stopHitAt > 800) {
                startScript()
                if (running) toggle.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            }
        }
        // Удержание старта: быстрое меню Shizuku mode
        var held = false
        val hold = Runnable {
            if (!running && panel != null && SystemClock.uptimeMillis() - stopHitAt > 1500) {
                held = true
                toggle.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                showModeMenu(lp0!!.x, lp0!!.y)
            }
        }
        toggle.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    held = false
                    ui.postDelayed(hold, 1000)
                }
                MotionEvent.ACTION_MOVE -> {
                    // палец ушёл с кнопки: удержание отменяется
                    if (e.x < 0 || e.y < 0 || e.x > v.width || e.y > v.height) ui.removeCallbacks(hold)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> ui.removeCallbacks(hold)
            }
            // после удержания отпускание не должно запускать скрипт
            held && e.actionMasked == MotionEvent.ACTION_UP
        }
        pip.setOnClickListener { if (!running) startPicker() }
        close.setOnClickListener { closeAll() }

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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp0 = lp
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
            if (running) return@setOnTouchListener true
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
                    // не даём увести за край, иначе меню открываются не там
                    lp.x = (startX + dx).coerceIn(0, maxOf(0, screen().width() - root.width))
                    lp.y = (startY + dy).coerceIn(0, maxOf(0, screen().height() - root.height))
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

    private fun closeAll() {
        stopScript()
        stopRecording()
        stopPicker()
        hidePanel()
    }

    // Shizuku mode: во время жестов «назад»/«домой» система отбирает касания у окон,
    // поэтому нажатия на Стоп и ✕ дополнительно ловим прямо с сенсора
    @Volatile
    private var zones = IntArray(0)

    private fun watchStop(script: Thread) = Thread {
        while (script.isAlive) {
            ui.post {
                val at = IntArray(2)
                zones = listOf(toggleBtn, closeBtn).flatMap { v ->
                    if (v == null || panel == null) listOf(0, 0, 0, 0) else {
                        v.getLocationOnScreen(at)
                        listOf(at[0], at[1], at[0] + v.width, at[1] + v.height)
                    }
                }.toIntArray()
            }
            val hit = ShizukuMode.hit(this, zones)
            if (hit > 0) ui.post {
                stopHitAt = SystemClock.uptimeMillis()
                if (hit == 1) stopScript() else closeAll()
            }
            try {
                Thread.sleep(30)
            } catch (e: InterruptedException) {
            }
        }
    }.start()

    // ---- быстрое меню режима ----

    private fun showModeMenu(px: Int, py: Int) {
        val wm = windowManager ?: return
        hideQuickList()
        val themed = android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Light)
        val ok = ShizukuMode.active()

        val box = LinearLayout(themed)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(14), dp(8), dp(14), dp(8))
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#B3E5FC"))
        bg.cornerRadius = dp(18).toFloat()
        box.background = bg

        val status = TextView(themed)
        status.text = if (ok) "Shizuku активен" else "Shizuku не активен"
        status.textSize = 11f
        status.setTextColor(if (ok) 0xFF2E7D32.toInt() else 0xFFC62828.toInt())
        box.addView(status)

        val sw = android.widget.Switch(themed)
        sw.text = "Shizuku mode"
        sw.textSize = 15f
        sw.setTextColor(Color.parseColor("#01579B"))
        sw.isChecked = ShizukuMode.enabled(this)
        sw.setOnClickListener {
            if (sw.isChecked && !ShizukuMode.active()) {
                sw.isChecked = false
                Toast.makeText(this, "Shizuku не активен. Подключите его в настройках", Toast.LENGTH_LONG).show()
            } else {
                ShizukuMode.set(this, sw.isChecked)
            }
            wake()
        }
        box.addView(sw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)))

        box.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) hideQuickList()
            true
        }

        // ниже панели, а если не влезает, то выше
        val w = dp(210)
        box.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val h = box.measuredHeight
        val dm = resources.displayMetrics
        val ph = panel?.height ?: dp(50)
        val gap = dp(4)
        var y = py + ph + gap
        if (y + h > screen().height() - dp(48)) y = maxOf(0, py - gap - h)

        val lp = WindowManager.LayoutParams(
            w,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = px.coerceIn(0, maxOf(0, dm.widthPixels - w))
        lp.y = y
        wm.addView(box, lp)
        quickList = box // закрывается вместе со списком скриптов
        wake()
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
        val room = screen().height() - y - dp(48)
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
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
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
                    screenshot(Recorder.active())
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

        val bSave = MiniIcon(this, MiniIcon.SAVE)
        bSave.setOnClickListener {
            val crops = pv.crops()
            if (crops.isEmpty()) {
                Toast.makeText(this, "Сначала выделите хотя бы одну область", Toast.LENGTH_SHORT).show()
            } else {
                ImageSavePanel(this, wm, frame, crops).show()
            }
        }

        fun paintMode(m: Int) {
            bSave.visibility = if (m == 1) View.VISIBLE else View.GONE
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
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("points", t))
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
        bUndo.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val side = bUndo.measuredHeight
        val saveLp = LinearLayout.LayoutParams(side, side)
        saveLp.setMargins(dp(2), 0, dp(2), 0)
        row.addView(bSave, saveLp)
        bar.addView(row)
        bar.addView(hint)

        // панель пипетки перетаскивается за фон или подсказку
        var downX = 0f
        var downY = 0f
        bar.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX - v.translationX
                    downY = e.rawY - v.translationY
                }
                MotionEvent.ACTION_MOVE -> {
                    v.translationX = (e.rawX - downX).coerceIn(-v.left.toFloat(), (frame.width - v.right).toFloat().coerceAtLeast(-v.left.toFloat()))
                    v.translationY = (e.rawY - downY).coerceIn(-v.top.toFloat(), (frame.height - v.bottom).toFloat().coerceAtLeast(-v.top.toFloat()))
                }
            }
            true
        }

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

    @Volatile
    private var scriptWindow: ScriptWindow? = null
    private var windowWarned = false

    private fun checkWindow(x: Int, y: Int) {
        if (windowWarned || scriptWindow?.covers(x, y) != true) return
        windowWarned = true
        report("Клик скрипта попал в окно меню: отодвиньте или сверните его")
    }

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
        val interp = Interpreter(this@ClickService)
        var win: ScriptWindow? = null
        prog.filterIsInstance<WindowStmt>().firstOrNull()?.let {
            interp.initWindow(it.spec)
            val w = ScriptWindow(this, it.spec, name, interp) { m -> report(m) }
            try {
                w.show()
                win = w
            } catch (e: Exception) {
                w.close()
                fail("Не удалось открыть окно: ${e.message}")
                return
            }
        }
        scriptWindow = win
        windowWarned = false
        // в скрипте есть что выполнять, кроме самого окна и названий
        val busy = prog.any { it !is WindowStmt && it !is PointDef && it !is ColorDef }
        val loopAll = Store.loop(this)
        images.clear() // картинки могли заменить
        folders.clear()
        shotIntervalMs = 350L
        multiWarned = false
        val t = Thread {
            try {
                clearTemp() // остатки, если прошлый запуск оборвался
                report("Старт: $name")
                if (busy && ShizukuMode.enabled(this)) ShizukuMode.prepare(this)
                do {
                    interp.runOnce(prog)
                } while (loopAll && busy)
                // с окном скрипт не заканчивается сам, только по «Стоп»
                while (win != null) Thread.sleep(200)
                report("Скрипт завершён")
            } catch (e: StopSignal) {
                report("Остановлено командой stop/break")
            } catch (e: InterruptedException) {
                report("Остановлено кнопкой")
            } catch (e: ScriptError) {
                // Если скрипт уже остановили, окно ошибки не нужно
                if (Thread.currentThread().isInterrupted) report("Остановлено кнопкой")
                else fail("Ошибка, строка ${e.line}: ${e.message}")
            } catch (e: Exception) {
                fail("Сбой: ${e.message}")
            } finally {
                ShizukuMode.release()
                ui.post { win?.close() }
                // не трогаем картинки, если уже запущен следующий скрипт
                if (worker == null || worker === Thread.currentThread()) {
                    Thread.interrupted()
                    clearTemp()
                    // доиграть звук после обычного конца, оборвать по «Стоп»
                    if (worker == null) Signals.stopSound()
                }
                if (worker == null) marks.clear() // остановили кнопкой
                running = false
                ui.post { updateToggle() }
            }
        }
        worker = t
        running = true
        hideQuickList()
        updateToggle()
        t.start()
        if (ShizukuMode.enabled(this)) watchStop(t)
    }

    fun stopScript() {
        worker?.interrupt()
        worker = null
    }

    // Крестик на панели: выключаем запись экрана, чтобы она не висела в фоне
    private fun stopRecording() {
        Recorder.cancel() // службу с уведомлением остановит onStop в Recorder
    }

    // ---- действия для интерпретатора ----

    override fun click(x: Int, y: Int) {
        val h = hand.get()
        if (h != null) {
            snapBmp = null
            h(Job(0L, x, y) { _ -> Thread.sleep(10) })
            return
        }
        val path = Path()
        path.moveTo(x.toFloat(), y.toFloat())
        checkWindow(x, y)
        marks.show(x, y, x, y, 0)
        if (ShizukuMode.enabled(this)) shizuku(x, y, x, y, 10) else gesture(path, 50)
    }

    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        val h = hand.get()
        if (h != null) {
            snapBmp = null
            h(Job(0L, x1, y1) { p -> p.move(x2, y2, maxOf(1L, ms)) })
            return
        }
        val path = Path()
        path.moveTo(x1.toFloat(), y1.toFloat())
        path.lineTo(x2.toFloat(), y2.toFloat())
        marks.show(x1, y1, x2, y2, ms)
        if (ShizukuMode.enabled(this)) shizuku(x1, y1, x2, y2, ms) else gesture(path, ms)
    }

    private var multiWarned = false

    // в ветке цикла внутри multitap: click, swipe и combo берут палец здесь
    private val hand = ThreadLocal<((Job) -> Unit)?>()

    override fun multi(fingers: List<Finger>, totalMs: Long) {
        snapBmp = null
        val total = maxOf(totalMs, fingers.maxOfOrNull { it.start + it.ms } ?: 0L)
        var reason = "включите Shizuku mode в настройках"
        if (ShizukuMode.enabled(this)) {
            try {
                if (ShizukuMode.multi(this, fingers, total) { marks.show(it.x1, it.y1, it.x2, it.y2, it.ms) }) {
                    lastActionAt = SystemClock.uptimeMillis()
                    return
                }
                reason = "не удалось получить доступ к сенсору"
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                throw ScriptError(0, "multitap: ${e.cause?.message ?: e.message}")
            }
        }
        if (!multiWarned) {
            multiWarned = true
            report("Команда multitap недоступна: $reason")
        }
        // блок пропускаем, но время выдерживаем, чтобы цикл не крутился вхолостую
        Thread.sleep(maxOf(10L, total))
    }

    // одиночный Combo: через Shizuku, а без него через спец. возможности
    override fun combo(job: Job) {
        snapBmp = null
        val h = hand.get()
        if (h != null) {
            h(job)
            return
        }
        val shizukuReady = try {
            ShizukuMode.enabled(this) && ShizukuMode.sender(this) != null
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            throw ScriptError(0, "combo: ${e.cause?.message ?: e.message}")
        }
        if (shizukuReady) combos(listOf(job), 0L) else accessibilityCombo(job)
        lastActionAt = SystemClock.uptimeMillis()
    }

    // Палец ведём кусками: каждый следующий продолжает предыдущий, не отрываясь от экрана
    private fun accessibilityCombo(job: Job) {
        var x = job.x.coerceAtLeast(0)
        var y = job.y.coerceAtLeast(0)
        var stroke: GestureDescription.StrokeDescription? = null
        var lost = false
        var dot: TouchMarks.Dot? = null

        // false = система прервала касание
        fun part(x2: Int, y2: Int, ms: Long, keep: Boolean): Boolean {
            val path = Path()
            path.moveTo(x.toFloat(), y.toFloat())
            if (x2 != x || y2 != y) path.lineTo(x2.toFloat(), y2.toFloat())
            val next = stroke?.continueStroke(path, 0, ms, keep)
                ?: GestureDescription.StrokeDescription(path, 0, ms, keep)
            val latch = CountDownLatch(1)
            var done = false
            val sent = dispatchGesture(
                GestureDescription.Builder().addStroke(next).build(),
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        done = true
                        latch.countDown()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        latch.countDown()
                    }
                }, null
            )
            // дожидаемся конца куска даже после Стоп, иначе палец не получится отпустить
            var stopped = false
            if (sent) while (true) {
                try {
                    latch.await(ms + 1000, TimeUnit.MILLISECONDS)
                    break
                } catch (e: InterruptedException) {
                    stopped = true
                }
            }
            if (stopped) Thread.currentThread().interrupt()
            stroke = next
            x = x2
            y = y2
            return done
        }

        fun go(x2: Int, y2: Int, ms: Long) {
            dot?.glide(x2, y2, ms)
            if (!part(x2, y2, ms, true)) {
                lost = true
                throw ScriptError(0, "combo: касание прервано (например, вы дотронулись до экрана)")
            }
            if (Thread.interrupted()) throw InterruptedException()
        }

        try {
            dot = marks.down(x, y)
            go(x, y, 10)
            job.run(object : Pen {
                override fun move(x2: Int, y2: Int, ms: Long) {
                    val x1 = x
                    val y1 = y
                    val tx = x2.coerceAtLeast(0)
                    val ty = y2.coerceAtLeast(0)
                    val count = maxOf(1L, ms / 100)
                    for (i in 1..count) {
                        go(
                            x1 + ((tx - x1) * i / count).toInt(),
                            y1 + ((ty - y1) * i / count).toInt(),
                            maxOf(1L, ms / count)
                        )
                    }
                }
            })
        } finally {
            if (stroke != null && !lost) part(x, y, 1, false)
            dot?.up()
        }
    }

    override fun combos(jobs: List<Job>, totalMs: Long) {
        snapBmp = null
        val send = try {
            if (ShizukuMode.enabled(this)) ShizukuMode.sender(this) else null
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            throw ScriptError(0, "combo: ${e.cause?.message ?: e.message}")
        }
        if (send == null) {
            throw ScriptError(0, "combo и циклы в multitap работают только в Shizuku mode (включите его в настройках)")
        }

        val busy = BooleanArray(10) // номера пальцев
        val errors = java.util.Collections.synchronizedList(ArrayList<Throwable>())
        val threads = ArrayList<Thread>()
        val t0 = SystemClock.uptimeMillis()
        shared = null
        sharing = true
        // один палец: нажать, выполнить движения, отпустить
        fun finger(job: Job) {
            var id = -1
            var x = job.x
            var y = job.y
            synchronized(busy) {
                id = busy.indexOfFirst { !it }
                if (id < 0) throw ScriptError(0, "не больше 10 пальцев одновременно")
                busy[id] = true
            }
            freshAfter.set(System.currentTimeMillis())
            val dot = marks.down(x, y)
            try {
                send(0, id, x.toFloat(), y.toFloat())
                var due = SystemClock.uptimeMillis()
                job.run(object : Pen {
                    override fun move(x2: Int, y2: Int, ms: Long) {
                        val x1 = x
                        val y1 = y
                        // продолжаем с планового конца прошлого отрезка, чтобы задержки не копились
                        val now = SystemClock.uptimeMillis()
                        val began = if (now - due in 0L..60L) due else now
                        due = began + ms
                        do {
                            Thread.sleep(8)
                            val k = ((SystemClock.uptimeMillis() - began).toFloat() / ms).coerceAtMost(1f)
                            x = (x1 + (x2 - x1) * k).toInt()
                            y = (y1 + (y2 - y1) * k).toInt()
                            send(1, id, x.toFloat(), y.toFloat())
                            dot?.move(x, y)
                        } while (k < 1f)
                        freshAfter.set(System.currentTimeMillis())
                    }
                })
            } finally {
                // палец отпускается всегда: конец, ошибка или Стоп
                send(2, id, x.toFloat(), y.toFloat())
                synchronized(busy) { busy[id] = false }
                dot?.up()
                freshAfter.set(System.currentTimeMillis())
            }
        }

        // у ветки с циклом своего пальца нет
        val noPen = object : Pen {
            override fun move(x: Int, y: Int, ms: Long) {}
        }

        for (job in jobs) threads.add(Thread {
            try {
                if (job.start > 0) Thread.sleep(job.start)
                if (job.loop) {
                    hand.set { finger(it) }
                    job.run(noPen)
                } else {
                    finger(job)
                }
            } catch (e: InterruptedException) {
            } catch (e: Throwable) {
                errors.add(e)
                // ошибка или stop() в одной ветке останавливает все: иначе бесконечный цикл её спрячет
                synchronized(threads) { threads.forEach { it.interrupt() } }
            }
        })
        try {
            synchronized(threads) { threads.forEach { it.start() } }
            threads.forEach { it.join() }
            val rest = totalMs - (SystemClock.uptimeMillis() - t0)
            if (errors.isEmpty() && rest > 0) Thread.sleep(rest)
        } finally {
            threads.forEach { it.interrupt() }
            var again = false
            for (t in threads) while (t.isAlive) {
                try { t.join() } catch (e: InterruptedException) { again = true }
            }
            sharing = false
            shared = null
            if (again) Thread.currentThread().interrupt()
        }
        errors.firstOrNull { it is StopSignal }?.let { throw it }
        errors.firstOrNull()?.let { throw it }
    }

    // ---- общий кадр и общие результаты поиска для Combo ----

    private class Shared(val bmp: Bitmap, val time: Long) {
        val found = HashMap<List<Int>, IntArray?>()
    }

    @Volatile
    private var sharing = false
    private var shared: Shared? = null
    private val frameLock = Any()
    private val freshAfter = ThreadLocal<Long>()

    // кадр годится, если он не старше интервала и снят после последнего действия этого пальца
    private fun sharedFrame(): Shared {
        synchronized(frameLock) {
        val old = shared
        if (old != null && old.time >= (freshAfter.get() ?: 0L) &&
            System.currentTimeMillis() - old.time < shotIntervalMs
        ) return old
        val bmp = screenshot()
        return Shared(bmp, lastShotAt).also { shared = it }
        }
    }

    override fun sleep(ms: Long) {
        snapBmp = null
        if (ms > 0) Thread.sleep(ms)
        if (sharing) freshAfter.set(System.currentTimeMillis())
    }

    override fun log(msg: String) {
        Store.addLog(this, msg)
    }

    override fun vibrate(ms: Long) {
        Signals.vibrate(this, ms)
    }

    override fun signal(text: String) {
        if (!Signals.notify(this, text)) log("notify: разрешите уведомления для Autoclicker")
    }

    override fun beep(name: String?) {
        if (name == null) {
            Signals.beep()
            return
        }
        val uri = ImageStore.sound(this, name)
            ?: throw ScriptError(0, "beep: нет звука «$name» в папке Documents/Autoclicker/_Звуки")
        try {
            Signals.play(this, name, uri)
        } catch (e: Exception) {
            throw ScriptError(0, "beep: не получилось проиграть «$name»")
        }
    }

    override fun setShotRate(perSec: Int) {
        if (perSec <= 3) {
            shotIntervalMs = maxOf(350L, 1000L / perSec)
        } else {
            if (!Recorder.ensure(this)) throw ScriptError(0, "fps: нет разрешения на запись экрана")
            shotIntervalMs = 1000L / perSec
        }
    }

    // Кадр может быть меньше экрана (запись идёт в 1080p), а скрипт считает в пикселях экрана
    private fun screen() =
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).maximumWindowMetrics.bounds

    override fun pixel(x: Int, y: Int): String {
        val bmp = frame()
        val s = screen()
        if (x < 0 || y < 0 || x >= s.width() || y >= s.height()) {
            throw ScriptError(0, "pixel($x, $y): точка вне экрана ${s.width()}x${s.height()}")
        }
        val c = bmp.getPixel(x * bmp.width / s.width(), y * bmp.height / s.height())
        return String.format("#%06X", c and 0xFFFFFF)
    }

    private fun search(bmp: Bitmap, color: Int, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): IntArray? {
        val s = screen()
        val sw = s.width()
        val sh = s.height()
        val l = maxOf(0, minOf(x1, x2))
        val t = maxOf(0, minOf(y1, y2))
        val r = minOf(sw - 1, maxOf(x1, x2))
        val b = minOf(sh - 1, maxOf(y1, y2))
        if (r < l || b < t) return null
        val pos = ColorFinder.find(
            bmp,
            l * bmp.width / sw, t * bmp.height / sh,
            r * bmp.width / sw, b * bmp.height / sh,
            color, tol
        )
        if (pos < 0) return null
        // середина найденного пикселя в координатах экрана, не выходя за область
        val fx = ((pos % bmp.width + 0.5) * sw / bmp.width).toInt().coerceIn(l, r)
        val fy = ((pos / bmp.width + 0.5) * sh / bmp.height).toInt().coerceIn(t, b)
        return intArrayOf(fx, fy)
    }

    override fun find(colors: List<String>, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): IntArray? {
        val targets = colors.map { Color.parseColor(it) }
        val bmp = frame()
        for (ci in targets.indices) {
            val p = search(bmp, targets[ci], x1, y1, x2, y2, tol) ?: continue
            return intArrayOf(p[0], p[1], ci)
        }
        return null
    }

    override fun findAll(colors: List<String>, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): Array<IntArray?> {
        val targets = colors.map { Color.parseColor(it) }
        if (!sharing) {
            val bmp = frame()
            return Array(targets.size) { search(bmp, targets[it], x1, y1, x2, y2, tol) }
        }
        val f = sharedFrame()
        return Array(targets.size) {
            val key = listOf(targets[it], x1, y1, x2, y2, tol)
            synchronized(f.found) {
                if (!f.found.containsKey(key)) f.found[key] = search(f.bmp, targets[it], x1, y1, x2, y2, tol)
                f.found[key]
            }
        }
    }

    private val images = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()

    // снимки capture живут отдельно от кэша файлов
    private val shots = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
    private val folders = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    private fun cached(name: String): Bitmap? = shots[name] ?: images[name] ?: try {
        ImageStore.lookup(this, Store.active(this), name)?.also { images[name] = it }
    } catch (e: Exception) {
        null
    }

    private fun image(name: String): Bitmap = cached(name)
        ?: throw ScriptError(0, "Картинка «$name» не найдена ни в папке скрипта, ни в ${ImageStore.INBOX}")

    // "враг/" -> все картинки папки
    private fun expand(name: String): List<String> = if (!name.endsWith("/")) listOf(name) else
        folders.getOrPut(name) { ImageStore.list(this, Store.active(this), name).map { name + it } }

    override fun exists(path: String): Boolean =
        if (path.endsWith("/")) expand(path).isNotEmpty() else cached(path) != null

    private fun forget(vararg names: String) {
        for (n in names) shots.remove(n)
        images.clear()
        folders.clear()
    }

    private fun files(action: () -> Unit) {
        if (ImageStore.root(this) == null) throw ScriptError(0, "storage: папка не выбрана, выберите её через пипетку")
        try {
            action()
        } catch (e: ScriptError) {
            throw e
        } catch (e: Exception) {
            throw ScriptError(0, "storage: ${e.message}")
        }
    }

    override fun saveImage(from: String, to: String) = files {
        ImageStore.put(this, Store.active(this), to, image(from))
        forget()
    }

    override fun moveImage(from: String, to: String) = files {
        ImageStore.move(this, Store.active(this), from, to)
        forget(from, to)
    }

    override fun deleteImage(path: String) = files {
        ImageStore.delete(this, Store.active(this), path)
        if (path.endsWith("/")) shots.keys.removeAll { it.startsWith(path) }
        forget(path)
    }

    private fun mem() = getSharedPreferences("mem_" + ImageStore.clean(Store.active(this)), MODE_PRIVATE)
    override fun memPut(name: String, value: String?) {
        mem().edit().putString(name, value).apply()
    }
    override fun memGet(name: String): String? = mem().getString(name, null)
    override fun memClear() {
        mem().edit().clear().apply()
    }

    override fun findImage(name: String, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): IntArray? {
        val all = expand(name)
        if (all.isEmpty()) throw ScriptError(0, "findImage: в папке «$name» нет картинок")
        val bmp = frame()
        val sw = screen().width()
        val sh = screen().height()
        val l = maxOf(0, minOf(x1, x2)) * bmp.width / sw
        val t = maxOf(0, minOf(y1, y2)) * bmp.height / sh
        val r = minOf(sw - 1, maxOf(x1, x2)) * bmp.width / sw
        val b = minOf(sh - 1, maxOf(y1, y2)) * bmp.height / sh
        var fit = false
        for (one in all) {
            val img = image(one)
            if (r - l + 1 < img.width || b - t + 1 < img.height) continue
            fit = true
            val pos = ColorFinder.findImage(bmp, img, l, t, r, b, tol)
            if (pos < 0) continue
            val cx = (pos % bmp.width + img.width / 2) * sw / bmp.width
            val cy = (pos / bmp.width + img.height / 2) * sh / bmp.height
            return intArrayOf(cx, cy)
        }
        if (!fit) throw ScriptError(0, "findImage: область меньше картинки «$name»")
        return null
    }

    override fun readNumber(font: String, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): Int {
        // без имени шрифта читает ML Kit, образцы не нужны
        if (font.isEmpty()) {
            val screenBmp = frame()
            val w = screen().width()
            val h = screen().height()
            val l = maxOf(0, minOf(x1, x2)) * screenBmp.width / w
            val t = maxOf(0, minOf(y1, y2)) * screenBmp.height / h
            val r = minOf(w - 1, maxOf(x1, x2)) * screenBmp.width / w
            val b = minOf(h - 1, maxOf(y1, y2)) * screenBmp.height / h
            if (r <= l || b <= t) throw ScriptError(0, "readNumber: пустая область")
            return TextOcr.number(Bitmap.createBitmap(screenBmp, l, t, r - l + 1, b - t + 1))
        }
        val dir = "_Шрифты/$font/"
        // цифру задаёт первый знак имени: 5, 5_2 и т.п.
        val samples = expand(dir).filter { it.substring(dir.length).firstOrNull() in '0'..'9' }
        if (samples.isEmpty()) throw ScriptError(0, "readNumber: нет образцов цифр в «$dir» в папке скрипта")
        val bmp = frame()
        val sw = screen().width()
        val sh = screen().height()
        val l = maxOf(0, minOf(x1, x2)) * bmp.width / sw
        val t = maxOf(0, minOf(y1, y2)) * bmp.height / sh
        val r = minOf(sw - 1, maxOf(x1, x2)) * bmp.width / sw
        val b = minOf(sh - 1, maxOf(y1, y2)) * bmp.height / sh
        class Hit(val x: Int, val w: Int, val digit: Char, val bad: Float)
        val hits = ArrayList<Hit>()
        for (one in samples) {
            val img = image(one)
            val found = ColorFinder.findEvery(bmp, img, l, t, r, b, tol)
            for (i in found.indices step 3) {
                hits.add(Hit(found[i], img.width, one[dir.length], found[i + 2].toFloat() / (img.width * img.height)))
            }
        }
        // сначала самые точные совпадения; те, что заметно налезают на них, отбрасываются
        val taken = ArrayList<Hit>()
        for (hit in hits.sortedWith(compareBy<Hit> { it.bad }.thenByDescending { it.w })) {
            val free = taken.none {
                minOf(it.x + it.w, hit.x + hit.w) - maxOf(it.x, hit.x) > minOf(it.w, hit.w) * 2 / 5
            }
            if (free) taken.add(hit)
        }
        if (taken.isEmpty()) return -1
        val text = taken.sortedBy { it.x }.take(9).joinToString("") { it.digit.toString() }
        return text.toInt()
    }

    override fun capture(name: String, x1: Int, y1: Int, x2: Int, y2: Int, keep: Boolean) {
        val bmp = frame()
        val sw = screen().width()
        val sh = screen().height()
        val l = maxOf(0, minOf(x1, x2)) * bmp.width / sw
        val t = maxOf(0, minOf(y1, y2)) * bmp.height / sh
        val r = minOf(sw - 1, maxOf(x1, x2)) * bmp.width / sw
        val b = minOf(sh - 1, maxOf(y1, y2)) * bmp.height / sh
        if (r <= l || b <= t) throw ScriptError(0, "capture: область пустая или вне экрана")
        val crop = Bitmap.createBitmap(bmp, l, t, r - l + 1, b - t + 1)
        val first = !shots.containsKey(name)
        shots[name] = crop
        if (keep) files {
            ImageStore.put(this, Store.active(this), "_capture/$name", crop)
            images.clear()
            folders.clear()
        }
        // файл нужен только чтобы посмотреть, что снялось; в цикле пишем один раз на имя
        if (!keep && first && ImageStore.root(this) != null) {
            try {
                ImageStore.save(this, ImageStore.TEMP, ImageStore.clean(name), crop)
            } catch (e: Exception) {
                Store.addLog(this, "capture: не удалось записать файл: ${e.message}")
            }
        }
    }

    private fun clearTemp() {
        images.clear()
        shots.clear()
        folders.clear()
        try {
            ImageStore.clearTemp(this)
        } catch (e: Exception) {
        }
    }

    @Volatile
    private var snapBmp: Bitmap? = null

    override fun snap() {
        snapBmp = null
        snapBmp = screenshot()
    }

    private fun frame(): Bitmap = if (sharing) sharedFrame().bmp else snapBmp ?: screenshot()

    private fun screenshot(useRecording: Boolean = shotIntervalMs < 300L): Bitmap {
        val interval = if (useRecording) shotIntervalMs else maxOf(350L, shotIntervalMs)
        val wait = interval - (System.currentTimeMillis() - lastShotAt)
        if (wait > 0) Thread.sleep(wait)
        lastShotAt = System.currentTimeMillis()
        val hideAt = SystemClock.uptimeMillis()
        val after = if (marks.hideForShot()) hideAt else lastActionAt
        try {
            return capture(useRecording, after)
        } finally {
            marks.showAfterShot()
        }
    }

    private fun capture(useRecording: Boolean, after: Long): Bitmap {
        if (useRecording) {
            return Recorder.frame(this, after)
                ?: throw ScriptError(0, "Запись экрана остановлена или не даёт кадры. Запустите скрипт заново")
        }
        val latch = CountDownLatch(1)
        var result: Bitmap? = null
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                val hb = screenshot.hardwareBuffer
                val hw = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                result = hw?.copy(Bitmap.Config.ARGB_8888, false)?.let { toSrgb(it) }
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

    // Скриншот бывает в широкой палитре (Display P3), а поиск на C++ читает байты как есть.
    // Переводим в sRGB, чтобы цвета совпадали с пипеткой и pixel()
    private fun toSrgb(src: Bitmap): Bitmap {
        val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
        if (src.colorSpace == srgb) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888, true, srgb)
        Canvas(out).drawBitmap(src, 0f, 0f, null)
        return out
    }

    private fun shizuku(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        snapBmp = null
        try {
            ShizukuMode.gesture(this, x1, y1, x2, y2, ms)
            lastActionAt = SystemClock.uptimeMillis()
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            throw ScriptError(0, "Shizuku: ${e.cause?.message ?: e.message}")
        }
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
        lastActionAt = SystemClock.uptimeMillis()
    }
}
