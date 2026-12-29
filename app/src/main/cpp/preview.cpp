// JNI wrapper around the UI that runs on the glasses. See Preview.kt.
#include <jni.h>

#include <cstring>

#include "ui.h"

namespace {
struct Screen {
  vo::Ui ui;
  vo::Canvas canvas;
};
Screen* screen(jlong handle) { return reinterpret_cast<Screen*>(handle); }
}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_dev_netrunners_visionone_glasses_Preview_create(JNIEnv*, jobject) {
  return reinterpret_cast<jlong>(new Screen);
}

JNIEXPORT void JNICALL Java_dev_netrunners_visionone_glasses_Preview_connected(JNIEnv*, jobject, jlong handle, jint now) {
  screen(handle)->ui.setConnected(true, now);
}

JNIEXPORT void JNICALL Java_dev_netrunners_visionone_glasses_Preview_battery(JNIEnv*, jobject, jlong handle, jint percent) {
  screen(handle)->ui.setBattery(percent);
}

JNIEXPORT void JNICALL Java_dev_netrunners_visionone_glasses_Preview_message(JNIEnv* env, jobject, jlong handle, jbyteArray data, jint now) {
  std::vector<uint8_t> message(env->GetArrayLength(data));
  env->GetByteArrayRegion(data, 0, static_cast<jsize>(message.size()), reinterpret_cast<jbyte*>(message.data()));
  screen(handle)->ui.onMessage(message, now);
}

JNIEXPORT jboolean JNICALL Java_dev_netrunners_visionone_glasses_Preview_draw(JNIEnv* env, jobject, jlong handle, jobject buffer, jint now) {
  Screen* s = screen(handle);
  if (!s->ui.render(s->canvas, now)) return JNI_FALSE;
  std::memcpy(env->GetDirectBufferAddress(buffer), s->canvas.data(), vo::kWidth * vo::kHeight * sizeof(uint16_t));
  return JNI_TRUE;
}

}  // extern "C"
