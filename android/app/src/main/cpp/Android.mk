HOST_DIR := $(call my-dir)
ROOT_DIR := $(HOST_DIR)/../../../../..

# The CPC core itself, as libretro.so
include $(ROOT_DIR)/jni/Android.mk

LOCAL_PATH := $(HOST_DIR)
include $(CLEAR_VARS)
LOCAL_MODULE := host
LOCAL_SRC_FILES := host.cpp screen.cpp
LOCAL_C_INCLUDES := $(ROOT_DIR)/libretro-common/include
LOCAL_CPPFLAGS := -std=c++17 -Wall
LOCAL_LDLIBS := -llog -landroid -laaudio -ldl -lEGL -lGLESv3
include $(BUILD_SHARED_LIBRARY)
