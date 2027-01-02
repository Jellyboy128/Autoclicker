package com.example.autoclicker

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator

// vibrate(), notify() и beep()
object Signals {
    private var player: MediaPlayer? = null
    private var playing: String? = null

    fun vibrate(c: Context, ms: Long) {
        val v = c.getSystemService(Vibrator::class.java) ?: return
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
        @Suppress("DEPRECATION")
        v.vibrate(VibrationEffect.createOneShot(ms.coerceIn(1L, 10000L), VibrationEffect.DEFAULT_AMPLITUDE), attrs)
    }

    // false, если нет разрешения на уведомления (тогда открывается запрос)
    fun notify(c: Context, text: String): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            c.startActivity(Intent(c, NotifyPermActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("script", "Сообщения скрипта", NotificationManager.IMPORTANCE_HIGH)
        )
        val note = Notification.Builder(c, "script")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Autoclicker")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .build()
        nm.notify(10, note)
        return true
    }

    // короткий системный «пик»
    fun beep() {
        val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 100)
        tone.startTone(ToneGenerator.TONE_PROP_BEEP, 200)
        Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, 400)
    }

    // пока этот же звук играет, повторный вызов не начинает его заново
    @Synchronized
    fun play(c: Context, name: String, uri: Uri) {
        if (playing == name && player != null) return
        stopSound()
        val m = MediaPlayer()
        try {
            m.setDataSource(c, uri)
            m.prepare()
            m.setOnCompletionListener { done(it) }
            m.start()
        } catch (e: Exception) {
            m.release()
            throw e
        }
        player = m
        playing = name
    }

    @Synchronized
    private fun done(m: MediaPlayer) {
        if (player === m) stopSound()
    }

    @Synchronized
    fun stopSound() {
        player?.release()
        player = null
        playing = null
    }
}

// Прозрачное окно с запросом разрешения на уведомления
class NotifyPermActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
        else finish()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        finish()
    }
}
