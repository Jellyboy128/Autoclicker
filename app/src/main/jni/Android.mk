LOCAL_PATH := $(call my-dir)

# ==========================================
# Цветопоиск (ColorFinder) - единственная библиотека C++
# ==========================================
include $(CLEAR_VARS)

LOCAL_MODULE    := autoclicker_colorfind
LOCAL_SRC_FILES := ColorFinder.cpp ColorFinder.h
LOCAL_C_INCLUDES := $(LOCAL_PATH)
LOCAL_LDLIBS    := -llog -land

LOCAL_CFLAGS    := -O3 -std=c++17 -fPIC
LOCAL_EXPORT_C_INCLUDES := $(LOCAL_PATH)

include $(BUILD_SHARED_LIBRARY)
