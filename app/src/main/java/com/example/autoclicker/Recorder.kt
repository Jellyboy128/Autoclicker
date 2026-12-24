package com.example.autoclicker

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.view.WindowManager
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// Запись экрана для fps от 4 до 60
object Recorder {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var latest: Image? = null
    private var cache: Bitmap? = null
    private var frameAt = 0L // когда пришёл последний кадр
    private var width = 0
    private var height = 0

    @Volatile
    private var waiting: CountDownLatch? = null

    // Панель закрыли: даже если разрешение дадут позже, запись не нужна
    @Volatile
    var cancelled = false
        private set

    private val handler by lazy {
        Handler(HandlerThread("capture").apply { start() }.looper)
    }

    @Synchronized
    fun active() = projection != null

    @Synchronized
    private fun isFresh(after: Long) = frameAt > after + 20

    // Вызывать из потока скрипта: ждёт ответа пользователя
    fun ensure(ctx: Context): Boolean {
        cancelled = false
        if (active()) return true
        val latch = CountDownLatch(1)
        waiting = latch
        ctx.startActivity(Intent(ctx, CaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        latch.await(60, TimeUnit.SECONDS)
        if (!active()) return false
        Thread.sleep(700) // ждём, пока окно разрешения исчезнет с экрана
        return true
    }

    fun cancel() {
        cancelled = true
        release()
    }

    fun answered() {
        waiting?.countDown()
    }

    private fun screenSize(ctx: Context): Pair<Int, Int> {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val b = wm.maximumWindowMetrics.bounds
        return b.width() to b.height()
    }

    // Запись в полном разрешении экрана: без уменьшения цвета не размазываются
    private fun captureSize(ctx: Context) = screenSize(ctx)

    private fun newReader(w: Int, h: Int): ImageReader {
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ src -> onFrame(src) }, handler)
        width = w
        height = h
        return r
    }

    @Synchronized
    private fun onFrame(src: ImageReader) {
        if (src !== reader) return
        val img = src.acquireLatestImage() ?: return
        latest?.close()
        latest = img
        cache = null
        frameAt = SystemClock.uptimeMillis()
    }

    @Synchronized
    fun start(ctx: Context, p: MediaProjection) {
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                release()
                ctx.stopService(Intent(ctx, CaptureService::class.java))
            }
        }, handler)
        val (w, h) = captureSize(ctx)
        val r = newReader(w, h)
        reader = r
        display = p.createVirtualDisplay(
            "autoclicker", w, h, ctx.resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler
        )
    }

    // После поворота экрана подгоняем запись под новый размер
    @Synchronized
    private fun resizeIfNeeded(ctx: Context) {
        val d = display ?: return
        val (w, h) = captureSize(ctx)
        if (w == width && h == height) return
        val old = reader
        latest?.close()
        latest = null
        cache = null
        val r = newReader(w, h)
        reader = r
        d.resize(w, h, ctx.resources.displayMetrics.densityDpi)
        d.surface = r.surface
        old?.close()
    }

    @Synchronized
    private fun convert(): Bitmap? {
        cache?.let { return it }
        val img = latest ?: return null
        val plane = img.planes[0]
        val rowPixels = plane.rowStride / plane.pixelStride
        val data = ByteBuffer.allocateDirect(plane.rowStride * height)
        plane.buffer.rewind()
        data.put(plane.buffer)
        data.rewind()
        var bmp = Bitmap.createBitmap(rowPixels, height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(data)
        if (rowPixels != width) bmp = Bitmap.createBitmap(bmp, 0, 0, width, height)
        cache = bmp
        return bmp
    }

    // after: время последнего действия, нужен кадр новее него.
    // Если экран не меняется, новых кадров нет, поэтому ждём не дольше 120 мс после действия
    fun frame(ctx: Context, after: Long): Bitmap? {
        if (!active()) return null
        resizeIfNeeded(ctx)
        while (!isFresh(after) && SystemClock.uptimeMillis() < after + 120) Thread.sleep(5)
        repeat(100) {
            convert()?.let { return it }
            Thread.sleep(20)
        }
        return null
    }

    @Synchronized
    fun release() {
        val p = projection ?: return
        projection = null
        display?.release()
        display = null
        latest?.close()
        latest = null
        cache = null
        reader?.close()
        reader = null
        p.stop()
    }
}

// Прозрачное окно, которое показывает запрос на запись экрана
class CaptureActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        // Без разрешения на уведомления в шторке не будет кнопки остановки
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        } else {
            askCapture()
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        askCapture()
    }

    private fun askCapture() {
        val m = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            m.createScreenCaptureIntent()
        }
        startActivityForResult(intent, 1)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == RESULT_OK && data != null) {
            startForegroundService(
                Intent(this, CaptureService::class.java)
                    .putExtra("code", resultCode)
                    .putExtra("data", data)
            )
        } else {
            Recorder.answered()
        }
        finish()
    }
}

// Служба с уведомлением: пока она жива, идёт запись
class CaptureService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == "stop") {
            Recorder.release()
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("capture", "Запись экрана", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, CaptureService::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE
        )
        val note = Notification.Builder(this, "capture")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("Autoclicker: идёт запись экрана")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Остановить запись", stop).build())
            .build()
        try {
            startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val m = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val data = intent.getParcelableExtra<Intent>("data")!!
            Recorder.start(this, m.getMediaProjection(intent.getIntExtra("code", 0), data)!!)
            if (Recorder.cancelled) {
                Recorder.release()
                stopSelf()
            }
        } catch (e: Exception) {
            Store.addLog(this, "Запись экрана не запустилась: ${e.message}")
            Recorder.release()
            stopSelf()
        }
        Recorder.answered()
        return START_NOT_STICKY
    }
}
