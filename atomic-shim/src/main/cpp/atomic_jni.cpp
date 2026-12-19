#include <jni.h>
#include <android/log.h>

#include <string>

#include "ggml-backend.h"

#define TAG "AtomicShim"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

#ifndef ATOMIC_ENGINE_COMMIT
#define ATOMIC_ENGINE_COMMIT "unknown"
#endif

// These are flipped by the build once the corresponding engine API is verified.
// Reporting a capability the engine does not provide is worse than reporting none.
#ifndef ATOMIC_FEATURE_TURBOQUANT
#define ATOMIC_FEATURE_TURBOQUANT 0
#endif
#ifndef ATOMIC_FEATURE_TURBOQUANT_LEVEL
#define ATOMIC_FEATURE_TURBOQUANT_LEVEL 0
#endif
#ifndef ATOMIC_FEATURE_MTP
#define ATOMIC_FEATURE_MTP 0
#endif

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *, void *) {
    ggml_backend_load_all();
    LOGI("loaded, engine commit %s", ATOMIC_ENGINE_COMMIT);
    return JNI_VERSION_1_6;
}

static std::string backend_name() {
    if (ggml_backend_dev_count() > 0) {
        const char * name = ggml_backend_dev_name(ggml_backend_dev_get(0));
        if (name != nullptr) return name;
    }
    return "cpu";
}

JNIEXPORT jstring JNICALL
Java_com_dark_tool_1neuron_shim_AtomicShim_nativeGetBackendInfo(JNIEnv * env, jclass) {
    std::string json = "{";
    json += "\"backend\":\"" + backend_name() + "\",";
    json += "\"engine_commit\":\"" + std::string(ATOMIC_ENGINE_COMMIT) + "\",";
    json += "\"turboquant\":";
    json += (ATOMIC_FEATURE_TURBOQUANT ? "true" : "false");
    json += ",\"level\":";
    json += std::to_string(ATOMIC_FEATURE_TURBOQUANT_LEVEL);
    json += ",\"mtp\":";
    json += (ATOMIC_FEATURE_MTP ? "true" : "false");
    json += "}";
    return env->NewStringUTF(json.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_dark_tool_1neuron_shim_AtomicShim_nativeIsTurboQuantAvailable(JNIEnv *, jclass) {
    return ATOMIC_FEATURE_TURBOQUANT ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_dark_tool_1neuron_shim_AtomicShim_nativeIsMtpAvailable(JNIEnv *, jclass) {
    return ATOMIC_FEATURE_MTP ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_dark_tool_1neuron_shim_AtomicShim_nativeGetTurboQuantLevel(JNIEnv *, jclass) {
    return ATOMIC_FEATURE_TURBOQUANT_LEVEL;
}

} // extern "C"
