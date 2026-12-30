LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)

LOCAL_MODULE    := scan
LOCAL_SRC_FILES := scan.c

# Align 64-bit ELF LOAD segments to 16 KB for Android 15+ 16 KB page-size devices.
ifneq ($(filter arm64-v8a x86_64,$(TARGET_ARCH_ABI)),)
LOCAL_LDFLAGS += -Wl,-z,max-page-size=16384
endif

include $(BUILD_EXECUTABLE)
