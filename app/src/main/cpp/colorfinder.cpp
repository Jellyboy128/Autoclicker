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

// ---- поиск картинки ----

static inline bool near(const uint8_t *a, const uint8_t *b, int tol) {
    return std::abs(a[0] - b[0]) <= tol && std::abs(a[1] - b[1]) <= tol && std::abs(a[2] - b[2]) <= tol;
}

// Число несовпавших точек картинки в позиции (x, y); прерывается, когда больше limit
static int misses(const uint8_t *scr, int ss, const uint8_t *img, int is, int w, int h,
                  int x, int y, int tol, int limit) {
    int bad = 0;
    for (int j = 0; j < h; j++) {
        const uint8_t *s = scr + (y + j) * ss + x * 4;
        const uint8_t *p = img + j * is;
        for (int i = 0; i < w; i++, s += 4, p += 4) {
            if (!near(s, p, tol) && ++bad > limit) return bad;
        }
    }
    return bad;
}

// Левый верхний угол картинки как y * ширина экрана + x, или -1
extern "C" JNIEXPORT jint JNICALL
Java_com_example_autoclicker_ColorFinder_findImage(
        JNIEnv *env, jobject, jobject screen, jobject image,
        jint left, jint top, jint right, jint bottom, jint tol) {
    AndroidBitmapInfo si, ii;
    if (AndroidBitmap_getInfo(env, screen, &si) != ANDROID_BITMAP_RESULT_SUCCESS) return -1;
    if (AndroidBitmap_getInfo(env, image, &ii) != ANDROID_BITMAP_RESULT_SUCCESS) return -1;
    if (si.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || ii.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return -1;
    const int w = ii.width, h = ii.height;
    if (left < 0 || top < 0 || right >= (int) si.width || bottom >= (int) si.height) return -1;
    const int maxX = right - w + 1, maxY = bottom - h + 1;

    void *sd = nullptr, *id = nullptr;
    if (AndroidBitmap_lockPixels(env, screen, &sd) != ANDROID_BITMAP_RESULT_SUCCESS) return -1;
    if (AndroidBitmap_lockPixels(env, image, &id) != ANDROID_BITMAP_RESULT_SUCCESS) {
        AndroidBitmap_unlockPixels(env, screen);
        return -1;
    }
    const uint8_t *scr = static_cast<const uint8_t *>(sd);
    const uint8_t *img = static_cast<const uint8_t *>(id);
    const int ss = si.stride, is = ii.stride;
    const int limit = w * h / 10;
    jint result = -1;

    for (int y = top; y <= maxY && result < 0; y++) {
        for (int x = left; x <= maxX; x++) {
            // быстрый отсев по 16 точкам
            int bad = 0;
            for (int k = 0; k < 16 && bad <= 3; k++) {
                const int i = (2 * (k % 4) + 1) * w / 8, j = (2 * (k / 4) + 1) * h / 8;
                if (!near(scr + (y + j) * ss + (x + i) * 4, img + j * is + i * 4, tol)) bad++;
            }
            if (bad > 3) continue;
            int best = misses(scr, ss, img, is, w, h, x, y, tol, limit);
            if (best > limit) continue;
            // уточняем положение: рядом может быть более точное совпадение
            int bx = x, by = y;
            for (int ny = y; ny <= y + 4 && ny <= maxY; ny++) {
                for (int nx = x - 4; nx <= x + 4; nx++) {
                    if (nx < left || nx > maxX) continue;
                    const int m = misses(scr, ss, img, is, w, h, nx, ny, tol, best);
                    if (m < best) { best = m; bx = nx; by = ny; }
                }
            }
            result = by * (int) si.width + bx;
            break;
        }
    }

    AndroidBitmap_unlockPixels(env, image);
    AndroidBitmap_unlockPixels(env, screen);
    return result;
}

// все подходящие позиции картинки: тройки x, y, число несовпавших точек
extern "C" JNIEXPORT jintArray JNICALL
Java_com_example_autoclicker_ColorFinder_findEvery(
        JNIEnv *env, jobject, jobject screen, jobject image,
        jint left, jint top, jint right, jint bottom, jint tol) {
    AndroidBitmapInfo si, ii;
    jint out[3000];
    int n = 0;
    void *sd = nullptr, *id = nullptr;
    if (AndroidBitmap_getInfo(env, screen, &si) == ANDROID_BITMAP_RESULT_SUCCESS &&
        AndroidBitmap_getInfo(env, image, &ii) == ANDROID_BITMAP_RESULT_SUCCESS &&
        si.format == ANDROID_BITMAP_FORMAT_RGBA_8888 && ii.format == ANDROID_BITMAP_FORMAT_RGBA_8888 &&
        left >= 0 && top >= 0 && right < (int) si.width && bottom < (int) si.height &&
        AndroidBitmap_lockPixels(env, screen, &sd) == ANDROID_BITMAP_RESULT_SUCCESS) {
        if (AndroidBitmap_lockPixels(env, image, &id) == ANDROID_BITMAP_RESULT_SUCCESS) {
            const int w = ii.width, h = ii.height;
            const int limit = w * h / 10;
            for (int y = top; y <= bottom - h + 1 && n < 3000; y++) {
                for (int x = left; x <= right - w + 1 && n < 3000; x++) {
                    const int m = misses(static_cast<const uint8_t *>(sd), si.stride,
                                         static_cast<const uint8_t *>(id), ii.stride, w, h, x, y, tol, limit);
                    if (m > limit) continue;
                    out[n++] = x;
                    out[n++] = y;
                    out[n++] = m;
                }
            }
            AndroidBitmap_unlockPixels(env, image);
        }
        AndroidBitmap_unlockPixels(env, screen);
    }
    jintArray res = env->NewIntArray(n);
    if (n > 0) env->SetIntArrayRegion(res, 0, n, out);
    return res;
}
