#ifndef COLOR_FINDER_H
#define COLOR_FINDER_H

#include <string>
#include <vector>
#include <cmath>

// Результат поиска цвета
struct FindResult {
    bool found;
    int x, y; // координаты найденного пикселя
    int color; // собственный цвет (сумма RGB)
    int dist; // расчетное расстояние до целевого цвета
};

// === БЫСТРЫЙ ПОИСК ЦВЕТА (для вызова из Kotlin через JNI) ===

// Поиск ОДНОГО цвета на экране
// pixels - массив пикселей ARGB 32-bit (указатель)
// width, height - размер экрана
// targetR, targetG, targetB - искомый цвет (0-255)
// tolerance - допуск (0-255), чем меньше, тем точнее
// searchX, searchY - начальные координаты области поиска
// scanWidth, scanHeight - размер сканируемой области
// Возвращает: индекс пикселя в массиве (offset = y*width+x) или -1 если не найдено
// Принцип: прямой перебор пикселей с ранним выходом — очень быстро для C++
inline int findColorFast(const unsigned char* pixels, int width, int height,
                          int targetR, int targetG, int targetB,
                          int tolerance, int searchX, int searchY,
                          int scanWidth, int scanHeight) {
    // Ограничиваем область поиска
    int endX = std::min(width, searchX + scanWidth);
    int endY = std::min(height, searchY + scanHeight);
    
    for (int y = searchY; y < endY; y++) {
        int baseOffset = y * width;
        for (int x = searchX; x < endX; x++) {
            int offset = baseOffset + x;
            // Получаем RGBA из ARGB (Android pixels обычно ARGB 8888)
            unsigned char r = pixels[offset * 4 + 2];
            unsigned char g = pixels[offset * 4 + 1];
            unsigned char b = pixels[offset * 4 + 0];
            
            // Быстрое сравнение с tolerances
            if (std::abs((int)r - targetR) <= tolerance &&
                std::abs((int)g - targetG) <= tolerance &&
                std::abs((int)b - targetB) <= tolerance) {
                return offset; // Нашли! Возвращаем offset в массиве пикселей
            }
        }
    }
    return -1; // Не нашли
}

// Поиск МНОГО цветов (все варианты)
// maxResults - максимальное количество результатов
// Возвращает: массив int где [0]=count, затем [1,2,3]=[x,y,color] для каждого
inline std::vector<int> findColorsFast(const unsigned char* pixels, int width, int height,
                                          int targetR, int targetG, int targetB,
                                          int tolerance, int maxResults,
                                          int searchX, int searchY,
                                          int scanWidth, int scanHeight) {
    std::vector<int> results;
    results.reserve(maxResults + 1); // +1 для count
    
    int endX = std::min(width, searchX + scanWidth);
    int endY = std::min(height, searchY + scanHeight);
    
    for (int y = searchY; y < endY && (int)results.size() < maxResults * 4; y++) { // *4 потому что каждый результат: x, y, color
        int baseOffset = y * width;
        for (int x = searchX; x < endX && (int)results.size() < maxResults * 4; x++) {
            int offset = baseOffset + x;
            unsigned char r = pixels[offset * 4 + 2];
            unsigned char g = pixels[offset * 4 + 1];
            unsigned char b = pixels[offset * 4 + 0];
            
            if (std::abs((int)r - targetR) <= tolerance &&
                std::abs((int)g - targetG) <= tolerance &&
                std::abs((int)b - targetB) <= tolerance) {
                
                // Добавляем: x, y, color
                results.push_back(x);
                results.push_back(y);
                results.push_back((int)r << 16 | (int)g << 8 | (int)b);
            }
        }
    }
    
    // Первый элемент - это количество найденных цветов
    if (results.empty()) {
        results.push_back(0);
    } else {
        // Вставляем count в начало
        std::vector<int> finalResults;
        finalResults.reserve(results.size() + 1);
        finalResults.push_back((int)(results.size() / 3)); // count = количество троек
        finalResults.insert(finalResults.end(), results.begin(), results.end());
        return finalResults;
    }
    
    return results;
}

// Вычисление среднего цвета области (упрощенно)
inline unsigned int averageColor(const unsigned char* pixels, int width, int height,
                                  int x1, int y1, int x2, int y2) {
    int sumR = 0, sumG = 0, sumB = 0, count = 0;
    
    int startX = std::max(0, x1);
    int startY = std::max(0, y1);
    int endX = std::min(width, x2);
    int endY = std::min(height, y2);
    
    for (int y = startY; y < endY; y++) {
        int baseOffset = y * width;
        for (int x = startX; x < endX; x++) {
            int offset = baseOffset + x;
            unsigned char r = pixels[offset * 4 + 2];
            unsigned char g = pixels[offset * 4 + 1];
            unsigned char b = pixels[offset * 4 + 0];
            sumR += (int)r;
            sumG += (int)g;
            sumB += (int)b;
            count++;
        }
    }
    
    if (count == 0) return 0x000000;
    
    return ((sumR / count) << 16) | ((sumG / count) << 8) | (sumB / count);
}

#endif // COLOR_FINDER_H
