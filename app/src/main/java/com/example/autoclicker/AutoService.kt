package com.example.autoclicker

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast
import rikka.shizuku.Shizuku

// Сам включает службу спец. возможностей, если есть Shizuku
object AutoService {
    @Volatile
    private var busy = false

    fun ensure(a: Activity) {
        if (busy || ClickService.instance != null) return
        busy = true
        val c = a.applicationContext
        Thread {
            try {
                // даём системе самой подключить службу, а Shizuku успеть ответить
                var i = 0
                while (i < 15 && ClickService.instance == null && (i < 5 || !ShizukuMode.active())) {
                    Thread.sleep(200)
                    i++
                }
                if (ClickService.instance == null && grant(c)) enable(c)
            } catch (e: Exception) {
                Store.addLog(c, "Не удалось включить спец. возможности: ${e.message}")
                a.runOnUiThread {
                    Toast.makeText(c, "Не удалось включить службу, причина в журнале", Toast.LENGTH_LONG).show()
                }
            } finally {
                busy = false
            }
        }.start()
    }

    private fun granted(c: Context) =
        c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    // Разрешение выдаётся через Shizuku один раз и остаётся до удаления приложения
    private fun grant(c: Context): Boolean {
        if (granted(c)) return true
        if (!ShizukuMode.active()) return false
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        method.isAccessible = true
        val cmd = arrayOf("pm", "grant", c.packageName, Manifest.permission.WRITE_SECURE_SETTINGS)
        val process = method.invoke(null, cmd, null, null) as Process
        val error = process.errorStream.bufferedReader().readText()
        process.waitFor()
        if (!granted(c)) error(error.ifBlank { "Shizuku не выдал разрешение" })
        return true
    }

    private fun enable(c: Context) {
        val resolver = c.contentResolver
        val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val me = ComponentName(c, ClickService::class.java)
        val all = (Settings.Secure.getString(resolver, key) ?: "").split(':').filter { it.isNotBlank() }
        val others = all.filter { ComponentName.unflattenFromString(it) != me }
        // Служба числится включённой, но не работает: сначала выключаем
        if (others.size != all.size) {
            Settings.Secure.putString(resolver, key, others.joinToString(":"))
            Thread.sleep(500)
        }
        Settings.Secure.putString(resolver, key, (others + me.flattenToString()).joinToString(":"))
        Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
    }
}
