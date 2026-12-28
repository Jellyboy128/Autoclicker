package com.example.autoclicker

import android.app.Activity
import android.content.Intent
import android.os.Bundle

// Принимает файл из другого приложения и передаёт его в окно самого Autoclicker.
// Нужна, потому что Telegram иначе открывает наше окно внутри себя.
class OpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri != null && intent?.action == Intent.ACTION_VIEW) {
            val open = Intent(this, MainActivity::class.java)
            open.action = Intent.ACTION_VIEW
            open.data = uri
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(open)
        }
        finish()
    }
}
