#include "ColorFinder.h"
#include <algorithm>

// === JNI ЭКСПОРТЫ ДЛЯ КОТЛИН ===

// --------------------------------------------------------
// 1. Одиночный поиск цвета
// Вызывать из Kotlin так:
// nativeFindColorFast(pixels, width, height, targetR, targetG, targetB, tolerance, searchX, searchY, scanWidth, scanHeight)
// Возвращает: индекс пикселя в массиве или -1
// --------------------------------------------------------
extern "C" int JNICALL
Java_com_example_autoclicker_ColorFinder_nativeFindColorFast(
        JNIEnv* env,
        jobject /* this */,
        jobject pixelsObj,
        jint width,
        jint height,
        jint targetR,
        jint targetG,
        jint targetB,
        jint tolerance,
        jint searchX,
        jint searchY,
        jint scanWidth,
        jint scanHeight) {

    // Получаем массив пикселей из Kotlin (jintArray = массив int в формате ARGB)
    jintArray pixelsArray = (jintArray) pixelsObj;
    jint* pixels = env->GetIntArrayElements(pixelsArray, nullptr);

    int result = findColorFast(pixels, width, height,
                               (unsigned char)targetR,
                               (unsigned char)targetG,
                               (unsigned char)targetB,
                               (int)tolerance,
                               (int)searchX, (int)searchY,
                               (int)scanWidth, (int)scanHeight);

    env->ReleaseIntArrayElements(pixelsArray, pixels, 0);
    return result;
}

// --------------------------------------------------------
// 2. Поиск МНОГО цветов
// Вызывать из Kotlin так:
// nativeFindColorsFast(pixels, width, height, targetR, targetG, targetB, tolerance, maxResults, searchX, searchY, scanWidth, scanHeight, resultsArray)
// В resultsArray[0] вернется count, затем по три int на каждый результат: x, y, color
// --------------------------------------------------------
extern "C" void JNICALL
Java_com_example_autoclicker_ColorFinder_nativeFindColorsFast(
        JNIEnv* env,
        jobject /* this */,
        jobject pixelsObj,
        jint width,
        jint height,
        jint targetR,
        jint targetG,
        jint targetB,
        jint tolerance,
        jint maxResults,
        jint searchX,
        jint searchY,
        jint scanWidth,
        jint scanHeight,
        jintArray resultsArray) {

    jintArray pixelsArray = (jintArray) pixelsObj;
    jint* pixels = env->GetIntArrayElements(pixelsArray, nullptr);

    std::vector<int> results = findColorsFast(pixels, width, height,
                    (unsigned char)targetR,
                    (unsigned char)targetG,
                    (unsigned char)targetB,
                    (int)tolerance,
                    (int)maxResults,
                    (int)searchX, (int)searchY,
                    (int)scanWidth, (int)scanHeight);

    // Устанавливаем результаты в массив Kotlin
    env->SetIntArrayElements(resultsArray, &results[0], (int)results.size());

    env->ReleaseIntArrayElements(pixelsArray, pixels, 0);
    // resultsArray теперь заполнен данными
}

// --------------------------------------------------------
// 3. Средний цвет области
// Вызывать из Kotlin так:
// nativeAverageColor(pixels, x1, y1, x2, y2)
// Возвращает: средний цвет в формате 0xRRGGBB (как int)
// --------------------------------------------------------
extern "C" jint JNICALL
Java_com_example_autoclicker_ColorFinder_nativeAverageColor(
        JNIEnv* env,
        jobject /* this */,
        jobject pixelsObj,
        jint x1,
        jint y1,
        jint x2,
        jint y2) {

    jintArray pixelsArray = (jintArray) pixelsObj;
    jint* pixels = env->GetIntArrayElements(pixelsArray, nullptr);

    unsigned int avg = averageColor(pixels, 0, 0, // width/height unused
                                     (int)x1, (int)y1,
                                     (int)x2, (int)y2);

    env->ReleaseIntArrayElements(pixelsArray, pixels, 0);
    return (jint)avg;
}
