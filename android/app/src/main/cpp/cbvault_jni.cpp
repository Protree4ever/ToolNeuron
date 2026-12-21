#include <jni.h>
#include <string>
#include <sstream>
#include <cstdio>
#include "cbvault.h"

static std::string escapeJsonJNI(const std::string& input) {
    std::ostringstream ss;
    for (unsigned char c : input) {
        switch (c) {
            case '"':  ss << "\\\""; break;
            case '\\': ss << "\\\\"; break;
            case '\b': ss << "\\b";  break;
            case '\f': ss << "\\f";  break;
            case '\n': ss << "\\n";  break;
            case '\r': ss << "\\r";  break;
            case '\t': ss << "\\t";  break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    ss << buf;
                } else {
                    ss << c;
                }
        }
    }
    return ss.str();
}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_localvault_nativebridge_VaultBridge_nativeOpen(
    JNIEnv* env, jobject, jstring jPath, jint vectorDim
) {
    const char* path = env->GetStringUTFChars(jPath, nullptr);
    bool ok = g_vault.open(path, static_cast<uint16_t>(vectorDim));
    env->ReleaseStringUTFChars(jPath, path);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_localvault_nativebridge_VaultBridge_nativeClose(JNIEnv*, jobject) {
    g_vault.close();
}

JNIEXPORT jlong JNICALL
Java_com_localvault_nativebridge_VaultBridge_nativeAppend(
    JNIEnv* env, jobject,
    jstring jTitle, jstring jBody,
    jfloatArray jEmbeddings, jint tokenCount, jint flags
) {
    const char* title = env->GetStringUTFChars(jTitle, nullptr);
    const char* body = env->GetStringUTFChars(jBody, nullptr);
    jfloat* emb = jEmbeddings ? env->GetFloatArrayElements(jEmbeddings, nullptr) : nullptr;

    uint64_t id = g_vault.appendEntry(
        title,
        body,
        emb,
        static_cast<uint32_t>(tokenCount),
        static_cast<uint32_t>(flags)
    );

    if (emb) env->ReleaseFloatArrayElements(jEmbeddings, emb, JNI_ABORT);
    env->ReleaseStringUTFChars(jTitle, title);
    env->ReleaseStringUTFChars(jBody, body);
    return static_cast<jlong>(id);
}

JNIEXPORT jlong JNICALL
Java_com_localvault_nativebridge_VaultBridge_nativeUpdate(
    JNIEnv* env, jobject,
    jlong oldId, jstring jTitle, jstring jBody,
    jfloatArray jEmbeddings, jint tokenCount, jint flags
) {
    const char* title = env->GetStringUTFChars(jTitle, nullptr);
    const char* body = env->GetStringUTFChars(jBody, nullptr);
    jfloat* emb = jEmbeddings ? env->GetFloatArrayElements(jEmbeddings, nullptr) : nullptr;

    uint64_t id = g_vault.updateEntry(
        static_cast<uint64_t>(oldId),
        title,
        body,
        emb,
        static_cast<uint32_t>(tokenCount),
        static_cast<uint32_t>(flags)
    );

    if (emb) env->ReleaseFloatArrayElements(jEmbeddings, emb, JNI_ABORT);
    env->ReleaseStringUTFChars(jTitle, title);
    env->ReleaseStringUTFChars(jBody, body);
    return static_cast<jlong>(id);
}

JNIEXPORT jboolean JNICALL
Java_com_localvault_nativebridge_VaultBridge_nativeDelete(
    JNIEnv*, jobject, jlong entryId
) {
    return g_vault.deleteEntry(static_cast<uint64_t>(entryId)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_localvault_nativebridge_VaultBridge_nativeSetFlags(
    JNIEnv*, jobject, jlong entryId, jint flags
) {
    return g_vault.setFlags(static_cast<uint64_t>(entryId), static_cast<uint32_t>(flags)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_localvault_nativebridge_VaultBridge_nativeGetByTitle(
    JNIEnv* env, jobject, jstring jTitle
) {
    const char* title = env->GetStringUTFChars(jTitle, nullptr);
    cbvault::VaultRecord rec{};
    bool found = g_vault.getByTitle(title, rec);
    env->ReleaseStringUTFChars(jTitle, title);

    if (!found) {
        return env->NewStringUTF("{\"found\":false}");
    }

    std::ostringstream ss;
    ss << "{\"found\":true,\"id\":" << rec.entry_id
       << ",\"hash\":" << rec.content_hash
       << ",\"flags\":" << rec.flags
       << ",\"title\":\"" << escapeJsonJNI(rec.title) << "\""
       << ",\"body\":\"" << escapeJsonJNI(rec.body) << "\"}";
    return env->NewStringUTF(ss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_localvault_nativebridge_VaultBridge_nativeListKeys(
    JNIEnv* env, jobject
) {
    auto items = g_vault.listActiveIndex();
    std::ostringstream ss;
    ss << "{\"count\":" << items.size() << ",\"entries\":[";
    for (size_t i = 0; i < items.size(); ++i) {
        if (i > 0) ss << ",";
        ss << "{\"id\":" << items[i].entry_id
           << ",\"hash\":" << items[i].content_hash
           << ",\"flags\":" << items[i].flags
           << ",\"title\":\"" << escapeJsonJNI(items[i].title) << "\"}";
    }
    ss << "]}";
    return env->NewStringUTF(ss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_localvault_nativebridge_VaultBridge_nativeSearchMaxSim(
    JNIEnv* env, jobject,
    jfloatArray jQueryEmb, jint queryTokens, jint topK
) {
    if (!jQueryEmb || queryTokens <= 0) {
        return env->NewStringUTF("{\"hits\":[]}");
    }

    jfloat* qEmb = env->GetFloatArrayElements(jQueryEmb, nullptr);
    auto hits = g_vault.searchMaxSim(
        qEmb,
        static_cast<uint32_t>(queryTokens),
        static_cast<uint32_t>(topK)
    );
    env->ReleaseFloatArrayElements(jQueryEmb, qEmb, JNI_ABORT);

    std::ostringstream ss;
    ss << "{\"hits\":[";
    for (size_t i = 0; i < hits.size(); ++i) {
        if (i > 0) ss << ",";
        ss << "{\"id\":" << hits[i].entry_id
           << ",\"score\":" << hits[i].maxsim_score
           << ",\"flags\":" << hits[i].flags
           << ",\"title\":\"" << escapeJsonJNI(hits[i].title) << "\""
           << ",\"body\":\"" << escapeJsonJNI(hits[i].body) << "\"}";
    }
    ss << "]}";
    return env->NewStringUTF(ss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_localvault_nativebridge_VaultBridge_nativeExtractBalancedJson(
    JNIEnv* env, jobject, jstring jRaw
) {
    const char* raw = env->GetStringUTFChars(jRaw, nullptr);
    char* extracted = rust_extract_balanced_json(raw);
    env->ReleaseStringUTFChars(jRaw, raw);

    if (!extracted) {
        return env->NewStringUTF("");
    }
    jstring result = env->NewStringUTF(extracted);
    rust_free_string(extracted);
    return result;
}

JNIEXPORT jint JNICALL
Java_com_localvault_nativebridge_VaultBridge_nativeFindToolCall(
    JNIEnv* env, jobject, jbyteArray jBuf
) {
    if (!jBuf) return -1;
    jsize len = env->GetArrayLength(jBuf);
    jbyte* ptr = env->GetByteArrayElements(jBuf, nullptr);
    int32_t idx = zig_find_tool_call(reinterpret_cast<const uint8_t*>(ptr), static_cast<size_t>(len));
    env->ReleaseByteArrayElements(jBuf, ptr, JNI_ABORT);
    return static_cast<jint>(idx);
}

} // extern "C"
