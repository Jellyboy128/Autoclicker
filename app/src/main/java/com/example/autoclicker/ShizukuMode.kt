package com.example.autoclicker

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.widget.Switch
import android.widget.Toast
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

// Shizuku mode: касания отправляются в систему с правами ADB
object ShizukuMode {
    private fun prefs(c: Context) = c.getSharedPreferences("shizuku", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("on", false)
    fun set(c: Context, v: Boolean) = prefs(c).edit().putBoolean("on", v).apply()

    fun gesture(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        if (!Shizuku.pingBinder()) error("Shizuku не запущен (после перезагрузки телефона его надо запускать заново)")
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) error("нет разрешения в Shizuku")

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

    // Нажали на переключатель в настройках
    fun onSwitch(a: Activity, sw: Switch) {
        if (!sw.isChecked) {
            set(a, false)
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
Нажмите «Подключить» и разрешите доступ. После перезагрузки телефона Shizuku нужно запускать заново. Спец. возможности Autoclicker тоже должны остаться включёнными."""
}
