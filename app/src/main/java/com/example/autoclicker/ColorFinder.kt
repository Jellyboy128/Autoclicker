package com.example.autoclicker

import android.graphics.Bitmap

// Поиск цвета на C++ (src/main/cpp/colorfinder.cpp)
object ColorFinder {
    init {
        System.loadLibrary("colorfinder")
    }

    external fun find(bmp: Bitmap, left: Int, top: Int, right: Int, bottom: Int, color: Int, tol: Int): Int

    external fun findEvery(bmp: Bitmap, img: Bitmap, left: Int, top: Int, right: Int, bottom: Int, tol: Int): IntArray

    external fun findImage(bmp: Bitmap, img: Bitmap, left: Int, top: Int, right: Int, bottom: Int, tol: Int): Int
}
