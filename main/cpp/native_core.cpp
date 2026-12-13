#include <jni.h>
#include <string>

extern "C" JNIEXPORT jstring JNICALL
Java_com_zihad_fileeditor_NativeBridge_helloNative(JNIEnv* env, jobject /* thiz */) {
    std::string msg = "Hello from C++ ARM64 .so!";
    return env->NewStringUTF(msg.c_str());
}
