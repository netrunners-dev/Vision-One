# The preview in the app runs the same drawing code as the glasses.
LOCAL_PATH := $(call my-dir)
FIRMWARE := ../../../../firmware/lib

include $(CLEAR_VARS)
LOCAL_MODULE := preview
LOCAL_SRC_FILES := preview.cpp \
    $(FIRMWARE)/protocol/src/protocol.cpp \
    $(FIRMWARE)/ui/src/canvas.cpp \
    $(FIRMWARE)/ui/src/font_data.cpp \
    $(FIRMWARE)/ui/src/ui.cpp
LOCAL_C_INCLUDES := $(LOCAL_PATH)/$(FIRMWARE)/protocol/src $(LOCAL_PATH)/$(FIRMWARE)/ui/src
include $(BUILD_SHARED_LIBRARY)
