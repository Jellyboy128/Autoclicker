package com.example.autoclicker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Looper
import android.view.View

// Пять ролей цвета: фон, плашки, кнопки, активное состояние, текст/значки
class Palette(
    val id: Int,
    val name: String,
    val bg: Int,
    val panel: Int,
    val button: Int,
    val active: Int,
    val ink: Int
)

object Theme {
    private const val OPAQUE = -0x1000000

    private fun pal(id: Int, name: String, bg: Int, panel: Int, button: Int, active: Int, ink: Int) =
        Palette(id, name, bg or OPAQUE, panel or OPAQUE, button or OPAQUE, active or OPAQUE, ink or OPAQUE)

    // первая палитра (голубая) это "эталон": именно её цвета записаны в коде интерфейса
    val all: List<Palette> = listOf(
        pal(0, "Голубая", 0xE1F5FE, 0xB3E5FC, 0x81D4FA, 0x0288D1, 0x01579B),
        pal(1, "Лавандовая", 0xEDE7F6, 0xD1C4E9, 0xB39DDB, 0x7E57C2, 0x4527A0),
        pal(2, "Мятная", 0xE8F5E9, 0xC8E6C9, 0xA5D6A7, 0x43A047, 0x1B5E20),
        pal(3, "Персиковая", 0xFFF3E0, 0xFFE0B2, 0xFFCC80, 0xFB8C00, 0xBF360C)
    )

    @Volatile
    var cur: Palette = all[0]

    // черновик редактора на время пересоздания экрана при смене темы
    var draftText: String? = null
    var draftName: String? = null
    var draftAt = 0L

    private fun prefs(c: Context) = c.getSharedPreferences("autoclicker", Context.MODE_PRIVATE)

    fun load(c: Context) {
        cur = all.getOrElse(prefs(c).getInt("theme", 0)) { all[0] }
    }

    fun set(c: Context, id: Int) {
        prefs(c).edit().putInt("theme", id).apply()
        cur = all.getOrElse(id) { all[0] }
    }

    // заменяет цвет голубой темы на соответствующий цвет выбранной
    fun map(c: Int): Int {
        val b = all[0]
        val p = cur
        return when (c) {
            b.bg -> p.bg
            b.panel -> p.panel
            b.button -> p.button
            b.active -> p.active
            b.ink -> p.ink
            else -> c
        }
    }
}

// Подменяет android.graphics.Color во всех файлах пакета, где НЕТ собственного импорта Color.
// Подмена работает только в главном потоке (интерфейс). Скрипты выполняются в рабочем потоке,
// поэтому цвета, которые ищет пользователь в findColor, никогда не меняются.
object Color {
    const val WHITE = android.graphics.Color.WHITE
    const val BLACK = android.graphics.Color.BLACK

    fun red(c: Int): Int = android.graphics.Color.red(c)
    fun green(c: Int): Int = android.graphics.Color.green(c)
    fun blue(c: Int): Int = android.graphics.Color.blue(c)
    fun rgb(r: Int, g: Int, b: Int): Int = android.graphics.Color.rgb(r, g, b)

    fun parseColor(s: String): Int {
        val base = android.graphics.Color.parseColor(s)
        if (Looper.myLooper() != Looper.getMainLooper()) return base
        return Theme.map(base)
    }
}

// Маленькая карточка темы для экрана настроек: полоска из пяти оттенков
class ThemeSwatch(ctx: Context, private val p: Palette, private val selected: Boolean) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clip = Path()

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val m = 2 * d
        rect.set(m, m, width - m, height - m)
        clip.reset()
        clip.addRoundRect(rect, 10 * d, 10 * d, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        val cols = intArrayOf(p.bg, p.panel, p.button, p.active, p.ink)
        val bw = rect.width() / cols.size
        paint.style = Paint.Style.FILL
        for (i in cols.indices) {
            paint.color = cols[i]
            c.drawRect(rect.left + i * bw, rect.top, rect.left + (i + 1) * bw + 1f, rect.bottom, paint)
        }
        c.restore()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (selected) 3 * d else 1 * d
        paint.color = if (selected) p.ink else 0xFFB0BEC5.toInt()
        c.drawRoundRect(rect, 10 * d, 10 * d, paint)
    }
}
