cmake_minimum_required(VERSION 3.22.1)
project(colorfinder CXX)

add_library(colorfinder SHARED colorfinder.cpp)
# -O3 нужен явно: в debug-сборке оптимизация по умолчанию выключена
target_compile_options(colorfinder PRIVATE -O3)
target_link_options(colorfinder PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(colorfinder jnigraphics)

add_library(touchmerge SHARED touchmerge.cpp)
target_link_options(touchmerge PRIVATE -Wl,-z,max-page-size=16384)
