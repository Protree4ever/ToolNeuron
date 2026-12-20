#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

#include "llama.h"

#if defined(__aarch64__)
#include <sched.h>
#endif

#if defined(__ARM_NEON) || defined(__ARM_NEON__)
#include <arm_neon.h>
#endif

namespace {

void pin_to_gold_cores() {
#if defined(__aarch64__)
    cpu_set_t cpuset;
    CPU_ZERO(&cpuset);
    for (int cpu = 4; cpu <= 7; ++cpu) CPU_SET(cpu, &cpuset);
    sched_setaffinity(0, sizeof(cpu_set_t), &cpuset);
#endif
}

llama_token resolve_special_token(const llama_vocab* vocab, const char* text) {
    std::vector<llama_token> buf(8);
    const int n = llama_tokenize(
        vocab, text, static_cast<int32_t>(std::strlen(text)),
        buf.data(), static_cast<int32_t>(buf.size()), false, true);
    return n == 1 ? buf[0] : LLAMA_TOKEN_NULL;
}

}  // namespace

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_dark_tool_neuron_shim_ColbertJni_nativeInit(JNIEnv* env, jobject, jstring modelPath) {
    pin_to_gold_cores();

    const char* path = env->GetStringUTFChars(modelPath, nullptr);
    if (path == nullptr) return nullptr;

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;

    llama_model* model = llama_model_load_from_file(path, mparams);
    env->ReleaseStringUTFChars(modelPath, path);
    if (model == nullptr) return nullptr;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = 512;
    cparams.n_batch = 512;
    cparams.n_ubatch = 512;
    cparams.n_threads = 4;
    cparams.n_threads_batch = 4;
    cparams.embeddings = true;
    // Per-token [seq_len, n_embd] output. Pooling would collapse it to [1, n_embd].
    cparams.pooling_type = LLAMA_POOLING_TYPE_NONE;

    llama_context* ctx = llama_init_from_model(model, cparams);
    if (ctx == nullptr) {
        llama_model_free(model);
        return nullptr;
    }

    jlong out[2] = {reinterpret_cast<jlong>(model), reinterpret_cast<jlong>(ctx)};
    jlongArray result = env->NewLongArray(2);
    if (result == nullptr) {
        llama_free(ctx);
        llama_model_free(model);
        return nullptr;
    }
    env->SetLongArrayRegion(result, 0, 2, out);
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_dark_tool_neuron_shim_ColbertJni_nativeFree(JNIEnv*, jobject, jlong modelPtr, jlong ctxPtr) {
    if (ctxPtr != 0) llama_free(reinterpret_cast<llama_context*>(ctxPtr));
    if (modelPtr != 0) llama_model_free(reinterpret_cast<llama_model*>(modelPtr));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_dark_tool_neuron_shim_ColbertJni_nativeEmbeddingDim(JNIEnv*, jobject, jlong modelPtr) {
    auto* model = reinterpret_cast<llama_model*>(modelPtr);
    return model == nullptr ? 0 : llama_model_n_embd(model);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_dark_tool_neuron_shim_ColbertJni_nativeEncode(
        JNIEnv* env, jobject, jlong modelPtr, jlong ctxPtr, jstring text, jboolean isQuery) {
    pin_to_gold_cores();

    auto* model = reinterpret_cast<llama_model*>(modelPtr);
    auto* ctx = reinterpret_cast<llama_context*>(ctxPtr);
    if (model == nullptr || ctx == nullptr) return nullptr;

    const llama_vocab* vocab = llama_model_get_vocab(model);
    const int nEmbd = llama_model_n_embd(model);
    if (nEmbd <= 0) return nullptr;

    const char* raw = env->GetStringUTFChars(text, nullptr);
    std::string input(raw == nullptr ? "" : raw);
    env->ReleaseStringUTFChars(text, raw);

    const llama_token bos = llama_vocab_bos(vocab);
    const llama_token prefix = isQuery
        ? resolve_special_token(vocab, "[Q]")
        : resolve_special_token(vocab, "[D]");
    const llama_token mask = resolve_special_token(vocab, "[MASK]");
    const int maxTokens = isQuery ? 32 : 512;

    std::vector<llama_token> textTokens(maxTokens + 16);
    int nText = llama_tokenize(
        vocab, input.c_str(), static_cast<int32_t>(input.size()),
        textTokens.data(), static_cast<int32_t>(textTokens.size()), false, true);
    if (nText < 0) nText = 0;

    std::vector<llama_token> tokens;
    tokens.reserve(maxTokens);
    if (bos != LLAMA_TOKEN_NULL) tokens.push_back(bos);
    if (prefix != LLAMA_TOKEN_NULL) tokens.push_back(prefix);

    const int remaining = maxTokens - static_cast<int>(tokens.size());
    const int copyCount = std::min(nText, std::max(0, remaining));
    for (int i = 0; i < copyCount; ++i) tokens.push_back(textTokens[i]);

    if (isQuery && mask != LLAMA_TOKEN_NULL) {
        while (static_cast<int>(tokens.size()) < 32) tokens.push_back(mask);
    }

    const int seqLen = static_cast<int>(tokens.size());
    if (seqLen == 0) return nullptr;

    llama_memory_clear(llama_get_memory(ctx), true);

    llama_batch batch = llama_batch_init(seqLen, 0, 1);
    batch.n_tokens = seqLen;
    for (int i = 0; i < seqLen; ++i) {
        batch.token[i] = tokens[i];
        batch.pos[i] = i;
        batch.n_seq_id[i] = 1;
        batch.seq_id[i][0] = 0;
        batch.logits[i] = 1;
    }

    if (llama_decode(ctx, batch) != 0) {
        llama_batch_free(batch);
        return nullptr;
    }

    std::vector<float> flat(static_cast<size_t>(seqLen) * nEmbd, 0.0f);
    for (int i = 0; i < seqLen; ++i) {
        const float* emb = llama_get_embeddings_ith(ctx, i);
        if (emb != nullptr) {
            std::memcpy(flat.data() + static_cast<size_t>(i) * nEmbd, emb, nEmbd * sizeof(float));
        }
    }
    llama_batch_free(batch);

    jfloatArray result = env->NewFloatArray(static_cast<jsize>(flat.size()));
    if (result != nullptr) {
        env->SetFloatArrayRegion(result, 0, static_cast<jsize>(flat.size()), flat.data());
    }
    return result;
}

namespace {

inline float dot_f32(const float* a, const float* b, int dims) {
#if defined(__ARM_NEON) || defined(__ARM_NEON__)
    float32x4_t s0 = vdupq_n_f32(0.0f);
    float32x4_t s1 = vdupq_n_f32(0.0f);
    float32x4_t s2 = vdupq_n_f32(0.0f);
    float32x4_t s3 = vdupq_n_f32(0.0f);
    int i = 0;
    for (; i + 16 <= dims; i += 16) {
        s0 = vmlaq_f32(s0, vld1q_f32(a + i), vld1q_f32(b + i));
        s1 = vmlaq_f32(s1, vld1q_f32(a + i + 4), vld1q_f32(b + i + 4));
        s2 = vmlaq_f32(s2, vld1q_f32(a + i + 8), vld1q_f32(b + i + 8));
        s3 = vmlaq_f32(s3, vld1q_f32(a + i + 12), vld1q_f32(b + i + 12));
    }
    float sum = vaddvq_f32(vaddq_f32(vaddq_f32(s0, s1), vaddq_f32(s2, s3)));
    for (; i < dims; ++i) sum += a[i] * b[i];
    return sum;
#else
    float sum = 0.0f;
    for (int i = 0; i < dims; ++i) sum += a[i] * b[i];
    return sum;
#endif
}

inline float dot_f32_i8(const float* q, const int8_t* d, int dims, float scale) {
#if defined(__ARM_NEON) || defined(__ARM_NEON__)
    float32x4_t s0 = vdupq_n_f32(0.0f);
    float32x4_t s1 = vdupq_n_f32(0.0f);
    int i = 0;
    for (; i + 8 <= dims; i += 8) {
        int16x8_t d16 = vmovl_s8(vld1_s8(d + i));
        float32x4_t lo = vcvtq_f32_s32(vmovl_s16(vget_low_s16(d16)));
        float32x4_t hi = vcvtq_f32_s32(vmovl_s16(vget_high_s16(d16)));
        s0 = vmlaq_f32(s0, vld1q_f32(q + i), lo);
        s1 = vmlaq_f32(s1, vld1q_f32(q + i + 4), hi);
    }
    float sum = vaddvq_f32(vaddq_f32(s0, s1));
    for (; i < dims; ++i) sum += q[i] * static_cast<float>(d[i]);
    return sum * scale;
#else
    float sum = 0.0f;
    for (int i = 0; i < dims; ++i) sum += q[i] * static_cast<float>(d[i]);
    return sum * scale;
#endif
}

}  // namespace

extern "C" JNIEXPORT jfloat JNICALL
Java_com_dark_tool_neuron_shim_ColbertJni_nativeMaxSimF32(
        JNIEnv* env, jobject, jfloatArray queryArr, jint qTokens,
        jfloatArray docArr, jint dTokens, jint dims) {
    if (qTokens <= 0 || dTokens <= 0 || dims <= 0) return 0.0f;
    jfloat* q = env->GetFloatArrayElements(queryArr, nullptr);
    jfloat* d = env->GetFloatArrayElements(docArr, nullptr);
    if (q == nullptr || d == nullptr) {
        if (q != nullptr) env->ReleaseFloatArrayElements(queryArr, q, JNI_ABORT);
        if (d != nullptr) env->ReleaseFloatArrayElements(docArr, d, JNI_ABORT);
        return 0.0f;
    }

    float total = 0.0f;
    for (int i = 0; i < qTokens; ++i) {
        const float* qv = q + static_cast<size_t>(i) * dims;
        float best = -1e9f;
        for (int j = 0; j < dTokens; ++j) {
            const float sim = dot_f32(qv, d + static_cast<size_t>(j) * dims, dims);
            if (sim > best) best = sim;
        }
        total += best;
    }

    env->ReleaseFloatArrayElements(queryArr, q, JNI_ABORT);
    env->ReleaseFloatArrayElements(docArr, d, JNI_ABORT);
    return total;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_com_dark_tool_neuron_shim_ColbertJni_nativeMaxSimInt8(
        JNIEnv* env, jobject, jfloatArray queryArr, jint qTokens,
        jbyteArray docArr, jfloatArray scalesArr, jint dTokens, jint dims) {
    if (qTokens <= 0 || dTokens <= 0 || dims <= 0) return 0.0f;
    jfloat* q = env->GetFloatArrayElements(queryArr, nullptr);
    jbyte* d = env->GetByteArrayElements(docArr, nullptr);
    jfloat* scales = env->GetFloatArrayElements(scalesArr, nullptr);
    if (q == nullptr || d == nullptr || scales == nullptr) {
        if (q != nullptr) env->ReleaseFloatArrayElements(queryArr, q, JNI_ABORT);
        if (d != nullptr) env->ReleaseByteArrayElements(docArr, d, JNI_ABORT);
        if (scales != nullptr) env->ReleaseFloatArrayElements(scalesArr, scales, JNI_ABORT);
        return 0.0f;
    }

    float total = 0.0f;
    for (int i = 0; i < qTokens; ++i) {
        const float* qv = q + static_cast<size_t>(i) * dims;
        float best = -1e9f;
        for (int j = 0; j < dTokens; ++j) {
            const auto* dv = reinterpret_cast<const int8_t*>(d) + static_cast<size_t>(j) * dims;
            const float sim = dot_f32_i8(qv, dv, dims, scales[j]);
            if (sim > best) best = sim;
        }
        total += best;
    }

    env->ReleaseFloatArrayElements(queryArr, q, JNI_ABORT);
    env->ReleaseByteArrayElements(docArr, d, JNI_ABORT);
    env->ReleaseFloatArrayElements(scalesArr, scales, JNI_ABORT);
    return total;
}
