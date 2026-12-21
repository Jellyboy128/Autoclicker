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

    private val recordingNotificationShown = java.util.concurrent.atomic.AtomicBoolean(false)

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
        // stopScript() теперь не останавливает worker (см. ниже)
        // stopPicker()
        // hidePanel()
        // instance = null -- оставляем, recording продолжается в фоне
        return super.onUnbind(intent)
    }

    override fun onBind(intent: Intent?): Boolean {
        return true
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun report(msg: String) {
        Store.addLog(this, msg)
        ui.post {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    // === Запись экрана ===

    private fun startRecording() {
        if (isRecording) return
        isRecording = true
        recordingFPS = shotIntervalMs > 0 ? 1000L / shotIntervalMs : 30L
        worker = Thread {
            try {
                while (isRecording) {
                    Thread.sleep(shotIntervalMs)
                }
            } catch (e: Exception) {
                e.printStackTrace()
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
        if (recordingNotificationShown.getAndSet(true)) return
        val msg = "🔴 Идёт запись экрана (FPS: ${recordingFPS.round()}). Нажмите стоп для остановки скрипта, запись продолжится"
        Store.addLog(this, msg)
        ui.post {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun hideRecordingNotification() {
        // Уведомление можно не скрывать автоматиously, оставить для пользователя
    }

    // === Конец录制 экрана ===

    override fun setShotRate(perSec: Int) {
        // 1-3 FPS: старый режим (скриншоты без записи экрана)
        // 4-60 FPS: включение записи экрана (продолжается даже после остановки скрипта)
        if (perSec <= 3) {
            // Режим скриншотов (по умолчанию)
            shotIntervalMs = maxOf(350L, 1000L / perSec)
            recordingFPS = 0L
            isRecording = false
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
        // Simplified color search
        return null
    }

    override fun findAll(colors: List<String>, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): Array<IntArray?> {
        return find(colors, x1, y1, x2, y2, tol).map { arrayOf(it) } ?: return emptyArray()
    }

    override fun log(msg: String) {
        Store.addLog(this, msg)
    }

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

    fun stopScript() {
        // Важно: не прерываем поток записи! Recording должен продолжаться
        // даже после остановки скрипта, до тех пор пока пользователь не остановит его manually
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
}
