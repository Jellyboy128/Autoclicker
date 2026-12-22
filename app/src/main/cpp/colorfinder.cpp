#include <jni.h>
#include <android/bitmap.h>
#include <cstdint>
#include <cstdlib>

// Ищет первый подходящий пиксель в области (включительно).
// Возвращает y * ширина + x или -1. Пиксели читаются прямо из Bitmap, без копирования.
extern "C" JNIEXPORT jint JNICALL
Java_com_example_autoclicker_ColorFinder_find(
        JNIEnv *env, jobject, jobject bitmap,
        jint left, jint top, jint right, jint bottom, jint color, jint tol) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return -1;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return -1;
    if (left < 0 || top < 0 || right >= (int) info.width || bottom >= (int) info.height) return -1;

    void *data = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &data) != ANDROID_BITMAP_RESULT_SUCCESS) return -1;

    const int tr = (color >> 16) & 0xFF;
    const int tg = (color >> 8) & 0xFF;
    const int tb = color & 0xFF;
    jint result = -1;

    for (int y = top; y <= bottom && result < 0; y++) {
        const uint8_t *p = static_cast<const uint8_t *>(data) + y * info.stride + left * 4;
        for (int x = left; x <= right; x++, p += 4) {
            if (std::abs(p[0] - tr) <= tol &&
                std::abs(p[1] - tg) <= tol &&
                std::abs(p[2] - tb) <= tol) {
                result = y * (int) info.width + x;
                break;
            }
        }
    }

    AndroidBitmap_unlockPixels(env, bitmap);
    return result;
}
