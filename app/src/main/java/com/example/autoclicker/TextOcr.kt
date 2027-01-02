package com.example.autoclicker

import android.graphics.Bitmap
import android.graphics.Canvas
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

// Чтение числа через ML Kit (модель приходит из сервисов Google)
object TextOcr {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    // -1, если цифр не видно. Вызывать только не из главного потока
    fun number(src: Bitmap): Int {
        // мелкие цифры распознаются плохо: увеличиваем и добавляем поля
        val k = maxOf(1f, 96f / src.height)
        val big = Bitmap.createScaledBitmap(src, (src.width * k).toInt(), (src.height * k).toInt(), true)
        val padded = Bitmap.createBitmap(big.width + 64, big.height + 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(padded)
        canvas.drawColor(big.getPixel(0, 0))
        canvas.drawBitmap(big, 32f, 32f, null)

        val result = try {
            Tasks.await(recognizer.process(InputImage.fromBitmap(padded, 0)), 10, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw ScriptError(0, "readNumber: ML Kit не сработал (возможно, модель ещё скачивается): ${e.cause?.message}")
        } catch (e: TimeoutException) {
            throw ScriptError(0, "readNumber: ML Kit не ответил за 10 секунд")
        }
        // берём одну строку: ту, где цифры самые крупные. Соседние надписи не приклеиваются
        val lines = result.textBlocks.flatMap { it.lines }
        var best = ""
        var bestHeight = -1
        for (line in lines) {
            val digits = line.elements.joinToString("") { digitsOf(it.text) }
            val height = line.boundingBox?.height() ?: 0
            if (digits.isNotEmpty() && height > bestHeight) {
                best = digits
                bestHeight = height
            }
        }
        // цифр не нашлось вовсе: возможно, одинокую 1 или 0 приняли за букву
        if (best.isEmpty()) {
            val word = result.text.trim()
            if (word.length == 1 && word[0] in "OoIl|") best = look(word)
        }
        return if (best.isEmpty()) -1 else best.take(9).toInt()
    }

    private const val ALIKE = "OoIl|"

    private fun look(s: String) = s.map { if (it == 'O' || it == 'o') '0' else if (it in ALIKE) '1' else it }.joinToString("")

    // похожие буквы считаются цифрами только внутри слова, где есть настоящая цифра и нет других букв
    private fun digitsOf(word: String): String {
        if (word.none { it in '0'..'9' }) return ""
        val numberLike = word.none { it.isLetter() && it !in ALIKE }
        return (if (numberLike) look(word) else word).filter { it in '0'..'9' }
    }
}
