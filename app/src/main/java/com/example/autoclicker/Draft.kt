package com.example.autoclicker

import android.content.Context

object Draft {
    private fun p(c: Context) = c.getSharedPreferences("autoclicker", Context.MODE_PRIVATE)

    fun save(c: Context, name: String, text: String, loaded: String?) {
        p(c).edit().putString("draft_name", name).putString("draft_text", text)
            .putString("draft_loaded", loaded).apply()
    }

    fun text(c: Context): String? = p(c).getString("draft_text", null)

    fun name(c: Context): String = p(c).getString("draft_name", "") ?: ""

    // какой сохранённый скрипт был открыт, когда делали черновик
    fun loaded(c: Context): String? = p(c).getString("draft_loaded", null)

    fun clear(c: Context) {
        p(c).edit().remove("draft_name").remove("draft_text").remove("draft_loaded").apply()
    }
}
