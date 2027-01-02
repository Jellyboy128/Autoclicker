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

        val text = try {
            Tasks.await(recognizer.process(InputImage.fromBitmap(padded, 0)), 10, TimeUnit.SECONDS).text
        } catch (e: ExecutionException) {
            throw ScriptError(0, "readNumber: ML Kit не сработал (возможно, модель ещё скачивается): ${e.cause?.message}")
        } catch (e: TimeoutException) {
            throw ScriptError(0, "readNumber: ML Kit не ответил за 10 секунд")
        }
        // похожие на цифры буквы считаем цифрами
        val digits = text.map {
            when (it) {
                'O', 'o' -> '0'
                'I', 'l', '|' -> '1'
                else -> it
            }
        }.filter { it in '0'..'9' }.take(9).joinToString("")
        return if (digits.isEmpty()) -1 else digits.toInt()
    }
}
