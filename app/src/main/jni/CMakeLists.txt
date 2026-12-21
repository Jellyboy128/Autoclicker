# CMakeLists.txt - только ColorFinder
cmake_minimum_required(VERSION 3.4.1)

add_library(autoclicker_colorfind SHARED
    jni/ColorFinder.cpp
    jni/ColorFinder.h
)
target_include_directories(autoclicker_colorfind PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/jni)
set_target_properties(autoclicker_colorfind PROPERTIES
    CXX_STANDARD 17
    CXX_STANDARD_REQUIRED ON
    OPTIMIZATION_FLAGS "-O3"
)
