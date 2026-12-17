#include <jni.h>
#include <string>
#include "sb_core.h"

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_studybuddy_probe_WhisperLib_initContext(JNIEnv * env, jobject, jstring path) {
    const char * p = env->GetStringUTFChars(path, nullptr);
    whisper_context * ctx = sb_init(p);
    env->ReleaseStringUTFChars(path, p);
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT jstring JNICALL
Java_com_studybuddy_probe_WhisperLib_transcribe(JNIEnv * env, jobject, jlong ctx, jint threads,
                                                 jfloatArray audio, jstring lang, jint audioCtx) {
    jsize n = env->GetArrayLength(audio);
    jfloat * data = env->GetFloatArrayElements(audio, nullptr);
    const char * l = env->GetStringUTFChars(lang, nullptr);
    std::string out = sb_transcribe(reinterpret_cast<whisper_context *>(ctx), threads, data, n, l, audioCtx);
    env->ReleaseStringUTFChars(lang, l);
    env->ReleaseFloatArrayElements(audio, data, JNI_ABORT);
    return env->NewStringUTF(out.c_str());
}

JNIEXPORT void JNICALL
Java_com_studybuddy_probe_WhisperLib_freeContext(JNIEnv *, jobject, jlong ctx) {
    sb_free(reinterpret_cast<whisper_context *>(ctx));
}

JNIEXPORT jstring JNICALL
Java_com_studybuddy_probe_WhisperLib_systemInfo(JNIEnv * env, jobject) {
    return env->NewStringUTF(sb_system_info());
}

}
