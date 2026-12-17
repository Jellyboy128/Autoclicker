package com.example.autoclicker

import android.content.Context

object CollapsePrefs {
    private fun p(c: Context) = c.getSharedPreferences("autoclicker", Context.MODE_PRIVATE)

    fun get(c: Context): Int = p(c).getInt("peek_lines", 10).coerceIn(1, 10)

    fun set(c: Context, v: Int) {
        p(c).edit().putInt("peek_lines", v.coerceIn(1, 10)).apply()
    }
}
