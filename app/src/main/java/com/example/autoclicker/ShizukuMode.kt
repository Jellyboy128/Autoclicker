package com.example.autoclicker

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.widget.Switch
import android.view.Surface
import android.view.WindowManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.widget.Toast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

// Shizuku mode: касания отправляются в систему с правами ADB
object ShizukuMode {
    private fun prefs(c: Context) = c.getSharedPreferences("shizuku", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("on", false)
    fun set(c: Context, v: Boolean) = prefs(c).edit().putBoolean("on", v).apply()

    // ---- общий тачскрин: палец пользователя и палец скрипта вместе ----

    @Volatile
    private var service: IBinder? = null
    private var mergeFailed = false

    private fun connectService(c: Context): IBinder {
        service?.let { if (it.pingBinder()) return it }
        val latch = CountDownLatch(1)
        val args = Shizuku.UserServiceArgs(ComponentName(c.packageName, TouchService::class.java.name))
            .daemon(false)
            .processNameSuffix("touch")
            .version(4)
        Shizuku.bindUserService(args, object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = binder
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        })
        latch.await(5, TimeUnit.SECONDS)
        return service ?: error("служба Shizuku не запустилась")
    }

    private fun call(s: IBinder, code: Int, fill: (Parcel) -> Unit = {}): String? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            fill(data)
            s.transact(code, data, reply, 0)
            return if (code == TouchService.START) reply.readString() else null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    // 1 = палец нажал на Стоп, 2 = на ✕, 0 = нет. rects: по 4 числа на кнопку, в пикселях экрана
    fun hit(c: Context, rects: IntArray): Int {
        val s = service ?: return 0
        if (rects.size != 8) return 0
        val map = mapper(c)
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            for (i in 0 until 8 step 4) {
                val (u1, v1) = map(rects[i].toFloat(), rects[i + 1].toFloat())
                val (u2, v2) = map(rects[i + 2].toFloat(), rects[i + 3].toFloat())
                for (f in floatArrayOf(minOf(u1, u2), minOf(v1, v2), maxOf(u1, u2), maxOf(v1, v2))) data.writeFloat(f)
            }
            s.transact(TouchService.HIT, data, reply, 0)
            reply.readInt()
        } catch (e: Exception) {
            0
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    // Начать запись касаний. Возвращает время начала (SystemClock.uptimeMillis)
    fun recordStart(c: Context): Long {
        checkAccess()
        mergeFailed = false
        val s = merged(c) ?: error("не удалось получить доступ к сенсору")
        return record(s, true)
    }

    private fun record(s: IBinder, on: Boolean): Long {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInt(if (on) 1 else 0)
            s.transact(TouchService.RECORD, data, reply, 0)
            return reply.readLong()
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    // очередная порция событий: по 5 чисел (мс, палец, 0 вниз / 1 движение / 2 вверх, u, v)
    fun recordRead(): IntArray {
        val s = service ?: error("служба Shizuku остановилась")
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            s.transact(TouchService.READ, data, reply, 0)
            return reply.createIntArray() ?: IntArray(0)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun recordStop() {
        try {
            service?.let { record(it, false) }
        } catch (e: Exception) {
        }
        release()
    }

    // доли сенсора -> экранные пиксели (обратное к mapper)
    fun unmapper(c: Context): (Float, Float) -> Pair<Int, Int> {
        val display = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val size = c.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val rotation = display.rotation
        return { u, v ->
            val (a, b) = when (rotation) {
                Surface.ROTATION_90 -> Pair(v, 1 - u)
                Surface.ROTATION_180 -> Pair(1 - u, 1 - v)
                Surface.ROTATION_270 -> Pair(1 - v, u)
                else -> Pair(u, v)
            }
            Pair(Math.round(a * size.width()), Math.round(b * size.height()))
        }
    }

    // Скрипт закончился: возвращаем экран системе
    fun release() {
        mergeFailed = false
        val s = service ?: return
        try {
            call(s, TouchService.STOP)
        } catch (e: Exception) {
        }
    }

    // false = объединить экран с пальцем не получилось
    private fun merged(c: Context): IBinder? {
        if (mergeFailed) return null
        try {
            val s = connectService(c)
            val err = call(s, TouchService.START)
            if (!err.isNullOrEmpty()) error(err)
            return s
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            mergeFailed = true
            Store.addLog(c, "Shizuku: палец и скрипт одновременно не работают: ${e.message}")
            return null
        }
    }

    private fun checkAccess() {
        if (!Shizuku.pingBinder()) error("Shizuku не запущен (откройте приложение Shizuku и проверьте, что он запущен)")
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) error("нет разрешения в Shizuku")
    }

    // Готовим виртуальный тачскрин до первой команды, чтобы она не опаздывала и не терялась
    fun prepare(c: Context) {
        if (!active()) return // ошибку покажет первое же касание
        if (merged(c) != null) Thread.sleep(300)
    }

    fun multi(c: Context, fingers: List<Finger>, total: Long, onStart: (Finger) -> Unit): Boolean {
        checkAccess()
        val s = merged(c) ?: return false
        play(c, s, fingers, total, onStart)
        return true
    }

    // null = объединить экран с пальцем не получилось
    fun sender(c: Context): ((Int, Int, Float, Float) -> Unit)? {
        checkAccess()
        return merged(c)?.let { touch(c, it) }
    }

    // экранные пиксели -> доли сенсора (он всегда считает в портретной ориентации)
    private fun mapper(c: Context): (Float, Float) -> Pair<Float, Float> {
        val display = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val size = c.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val rotation = display.rotation
        return { x, y ->
            val a = x / size.width()
            val b = y / size.height()
            when (rotation) {
                Surface.ROTATION_90 -> Pair(1 - b, a)
                Surface.ROTATION_180 -> Pair(1 - a, 1 - b)
                Surface.ROTATION_270 -> Pair(b, 1 - a)
                else -> Pair(a, b)
            }
        }
    }

    private fun touch(c: Context, s: IBinder): (Int, Int, Float, Float) -> Unit {
        val map = mapper(c)
        return { action, id, x, y ->
            val (u, v) = map(x, y)
            call(s, TouchService.FINGER) {
                it.writeInt(action)
                it.writeInt(id)
                it.writeFloat(u.coerceIn(0f, 1f))
                it.writeFloat(v.coerceIn(0f, 1f))
            }
        }
    }

    // Ведёт все пальцы по общей шкале времени
    private fun play(c: Context, s: IBinder, fingers: List<Finger>, total: Long, onStart: (Finger) -> Unit) {
        val send = touch(c, s)

        val waiting = ArrayList(fingers.sortedBy { it.start })
        val active = arrayOfNulls<Finger>(10)
        val began = LongArray(10)
        val t0 = SystemClock.uptimeMillis()
        try {
            while (true) {
                val now = SystemClock.uptimeMillis() - t0
                // сначала отпускаем и двигаем, потом нажимаем новые
                for (i in active.indices) {
                    val f = active[i] ?: continue
                    val k = ((now - began[i]).toFloat() / f.ms).coerceAtMost(1f)
                    val x = f.x1 + (f.x2 - f.x1) * k
                    val y = f.y1 + (f.y2 - f.y1) * k
                    if (k >= 1f) {
                        if (f.x1 != f.x2 || f.y1 != f.y2) send(1, i, x, y)
                        send(2, i, x, y)
                        active[i] = null
                    } else {
                        send(1, i, x, y)
                    }
                }
                while (waiting.isNotEmpty() && waiting[0].start <= now) {
                    val i = active.indexOfFirst { it == null }
                    if (i < 0) error("не больше 10 пальцев одновременно")
                    val f = waiting.removeAt(0)
                    onStart(f)
                    send(0, i, f.x1.toFloat(), f.y1.toFloat())
                    active[i] = f
                    began[i] = now
                }
                if (waiting.isEmpty() && active.all { it == null } && now >= total) break
                Thread.sleep(if (active.any { it != null }) 8L else 2L)
            }
        } finally {
            // остановили посреди жеста: поднимаем все пальцы
            for (i in active.indices) {
                val f = active[i] ?: continue
                send(2, i, f.x2.toFloat(), f.y2.toFloat())
            }
        }
        Thread.sleep(5)
    }

    fun gesture(c: Context, x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        if (!Shizuku.pingBinder()) error("Shizuku не запущен (откройте приложение Shizuku и проверьте, что он запущен)")
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) error("нет разрешения в Shizuku")
        val s = merged(c)
        if (s != null) {
            play(c, s, listOf(Finger(0, x1, y1, x2, y2, maxOf(1L, ms))), ms) {}
            // после свайпа даём системе начать реакцию, иначе следующий жест попадёт в анимацию
            if (x1 != x2 || y1 != y2) Thread.sleep(100)
            return
        }

        HiddenApiBypass.addHiddenApiExemptions("Landroid/hardware/input/")
        val binder = ShizukuBinderWrapper(SystemServiceHelper.getSystemService("input"))
        val input = Class.forName("android.hardware.input.IInputManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
        val inject = Class.forName("android.hardware.input.IInputManager")
            .getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)

        val down = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                inject.invoke(input, e, 2)
            } finally {
                e.recycle()
            }
        }

        var x = x1.toFloat()
        var y = y1.toFloat()
        var finished = false
        send(MotionEvent.ACTION_DOWN, x, y)
        try {
            while (true) {
                val t = SystemClock.uptimeMillis() - down
                if (t >= ms) break
                Thread.sleep(minOf(8L, ms - t))
                val k = ((SystemClock.uptimeMillis() - down).toFloat() / ms).coerceAtMost(1f)
                x = x1 + (x2 - x1) * k
                y = y1 + (y2 - y1) * k
                send(MotionEvent.ACTION_MOVE, x, y)
            }
            send(MotionEvent.ACTION_UP, x2.toFloat(), y2.toFloat())
            finished = true
        } finally {
            // Скрипт остановили посреди жеста: отпускаем палец
            if (!finished) send(MotionEvent.ACTION_CANCEL, x, y)
        }
        Thread.sleep(5) // чтобы кнопку стоп всё ещё можно было нажать
    }

    // Shizuku запущен и доступ уже выдан
    fun active() = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) {
        false
    }

    // Нажали на переключатель в настройках
    fun onSwitch(a: Activity, sw: Switch) {
        if (!sw.isChecked) {
            set(a, false)
            return
        }
        // Уже подключён: включаем сразу, без инструкции
        if (active()) {
            set(a, true)
            return
        }
        sw.isChecked = false
        AlertDialog.Builder(a)
            .setTitle("Как подключить Shizuku")
            .setMessage(GUIDE)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Подключить") { _, _ -> connect(a, sw) }
            .show()
    }

    private fun connect(a: Activity, sw: Switch) {
        fun toast(s: String) = Toast.makeText(a, s, Toast.LENGTH_LONG).show()
        fun turnOn() {
            set(a, true)
            sw.isChecked = true
            toast("Shizuku mode включён")
        }
        if (!Shizuku.pingBinder()) {
            toast("Shizuku не запущен. Пройдите инструкцию и попробуйте ещё раз")
        } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            turnOn()
        } else {
            Shizuku.addRequestPermissionResultListener(object : Shizuku.OnRequestPermissionResultListener {
                override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                    Shizuku.removeRequestPermissionResultListener(this)
                    if (grantResult == PackageManager.PERMISSION_GRANTED) turnOn()
                    else toast("Разрешение не выдано. Его можно включить в приложении Shizuku")
                }
            })
            Shizuku.requestPermission(1)
        }
    }

    private const val GUIDE = """УСТАНОВКА
1. Скачайте Shizuku из Google Play или с github.com/RikkaApps/Shizuku/releases
2. Настройки → О телефоне → 7 раз нажмите на номер сборки (на Xiaomi: версию ОС).
3. Откройте «Для разработчиков» (на Xiaomi в «Расширенных настройках»).
4. На Xiaomi/POCO обязательно включите «Отладка по USB (Настройки безопасности)», иначе нажатия не пройдут.

БЕЗ ПК, ПО WI-FI (Android 11+)
1. Подключитесь к Wi-Fi, в «Для разработчиков» включите «Отладка по Wi-Fi».
2. В Shizuku в разделе беспроводной отладки нажмите «Сопряжение».
3. В «Отладке по Wi-Fi» выберите «Подключить с помощью кода» и введите код в уведомлении Shizuku.
4. Вернитесь в Shizuku и нажмите «Запуск».
Если на Xiaomi нет поля для кода: Настройки → Уведомления → стиль шторки «Android».

ЧЕРЕЗ USB И ПК
1. На ПК скачайте Android SDK Platform-Tools и распакуйте.
2. На телефоне включите «Отладка по USB», подключите кабель.
3. В папке platform-tools откройте терминал, введите adb devices и разрешите отладку на телефоне.
4. В Shizuku в разделе запуска через компьютер нажмите «Посмотреть команду» и выполните её на ПК.

ПОТОМ
Нажмите «Подключить» и разрешите доступ. Перезагружать телефон не нужно. Если после очередной перезагрузки Shizuku не запустился сам, запустите его в приложении Shizuku. Спец. возможности вручную включать не нужно: при открытии приложения Autoclicker включит их сам через Shizuku."""
}
