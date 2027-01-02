package com.example.autoclicker

import android.graphics.Bitmap

// Режет картинку с числом на отдельные цифры по пустым промежуткам между ними
object DigitCut {
    // null, если на картинке не получается выделить ровно count цифр
    fun cut(src: Bitmap, count: Int): List<Bitmap>? {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)

        // цвет фона: середина по точкам рамки
        val border = ArrayList<Int>()
        for (x in 0 until w) {
            border.add(px[x])
            border.add(px[(h - 1) * w + x])
        }
        for (y in 0 until h) {
            border.add(px[y * w])
            border.add(px[y * w + w - 1])
        }
        val bg = IntArray(3) { k -> border.map { (it shr (16 - 8 * k)) and 255 }.sorted()[border.size / 2] }

        // пробуем разную чувствительность, пока число кусков не совпадёт
        for (limit in intArrayOf(60, 90, 40, 120, 160)) {
            val ink = BooleanArray(w * h) { i ->
                (0..2).any { k -> Math.abs(((px[i] shr (16 - 8 * k)) and 255) - bg[k]) > limit }
            }
            val runs = ArrayList<IntRange>()
            var from = -1
            for (x in 0..w) {
                val filled = x < w && (0 until h).any { ink[it * w + x] }
                if (filled && from < 0) from = x
                if (!filled && from >= 0) {
                    // отдельные точки мусора пропускаем
                    val dots = (from until x).sumOf { cx -> (0 until h).count { ink[it * w + cx] } }
                    if (dots > 3) runs.add(from until x)
                    from = -1
                }
            }
            // двоеточие, точка, минус и мусор намного ниже цифр: их выбрасываем
            val tall = runs.map { r -> (0 until h).count { y -> r.any { ink[y * w + it] } } }
            val max = tall.maxOrNull() ?: continue
            val digits = runs.filterIndexed { i, _ -> tall[i] * 10 >= max * 6 }
            if (digits.size != count) continue
            // высота общая для всех цифр
            val rows = (0 until h).filter { y -> digits.any { r -> r.any { ink[y * w + it] } } }
            val top = rows.first()
            val height = rows.last() - top + 1
            return digits.map { Bitmap.createBitmap(src, it.first, top, it.last - it.first + 1, height) }
        }
        return null
    }
}
