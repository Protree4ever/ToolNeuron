#include <jni.h>
#include <string>
#include <vector>
#include <mutex>
#include <cstring>
#include <cstdlib>
#include "llama.h"

static llama_model* g_chat_model = nullptr;
static llama_context* g_chat_ctx = nullptr;

static llama_model* g_colbert_model = nullptr;
static llama_context* g_colbert_ctx = nullptr;

static std::mutex g_llama_mtx;

static char* allocLlamaCStr(const std::string& s) {
    char* out = static_cast<char*>(std::malloc(s.size() + 1));
    if (out) {
        std::memcpy(out, s.data(), s.size());
        out[s.size()] = '\0';
    }
    return out;
}

extern "C" {

bool llama_bridge_load_chat(const char* model_path, int32_t n_ctx, int32_t n_threads) {
    std::lock_guard<std::mutex> lock(g_llama_mtx);
    if (g_chat_ctx) {
        llama_free(g_chat_ctx);
        g_chat_ctx = nullptr;
    }
    if (g_chat_model) {
        llama_model_free(g_chat_model);
        g_chat_model = nullptr;
    }

    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;       // Pure Kryo 280 ARMv8.2-A NEON + dotprod
    mparams.use_mmap = true;        // Zero-copy paging from UFS 2.1 flash
    mparams.use_mlock = false;      // Safe for 6 GB RAM ceiling

    g_chat_model = llama_model_load_from_file(model_path, mparams);
    if (!g_chat_model) return false;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = n_ctx > 0 ? n_ctx : 4096;
    cparams.n_batch = 256;
    cparams.n_ubatch = 256;
    cparams.n_threads = n_threads > 0 ? n_threads : 4;        // Pinned to 4x Kryo 280 Gold cores
    cparams.n_threads_batch = n_threads > 0 ? n_threads : 4;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;  // -fa on
    cparams.type_k = GGML_TYPE_Q8_0;                          // Q8_0 K cache
    cparams.type_v = GGML_TYPE_Q8_0;                          // Q8_0 V cache

    g_chat_ctx = llama_init_from_model(g_chat_model, cparams);
    return g_chat_ctx != nullptr;
}

bool llama_bridge_load_colbert(const char* model_path, int32_t n_threads) {
    std::lock_guard<std::mutex> lock(g_llama_mtx);
    if (g_colbert_ctx) {
        llama_free(g_colbert_ctx);
        g_colbert_ctx = nullptr;
    }
    if (g_colbert_model) {
        llama_model_free(g_colbert_model);
        g_colbert_model = nullptr;
    }

    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    mparams.use_mmap = true;
    mparams.use_mlock = false;

    g_colbert_model = llama_model_load_from_file(model_path, mparams);
    if (!g_colbert_model) return false;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = 512;
    cparams.n_batch = 256;
    cparams.n_ubatch = 256;
    cparams.n_threads = n_threads > 0 ? n_threads : 4;
    cparams.n_threads_batch = n_threads > 0 ? n_threads : 4;
    cparams.embeddings = true;
    cparams.pooling_type = LLAMA_POOLING_TYPE_NONE; // Keep every token vector for ColBERT MaxSim

    g_colbert_ctx = llama_init_from_model(g_colbert_model, cparams);
    return g_colbert_ctx != nullptr;
}

char* llama_bridge_generate(const char* prompt, int32_t max_tokens, float temp) {
    std::lock_guard<std::mutex> lock(g_llama_mtx);
    if (!g_chat_model || !g_chat_ctx || !prompt) {
        return allocLlamaCStr("");
    }

    const llama_vocab* vocab = llama_model_get_vocab(g_chat_model);
    std::string text(prompt);

    std::vector<llama_token> tokens(text.size() + 16);
    int32_t n_tokens = llama_tokenize(
        vocab, text.c_str(), static_cast<int32_t>(text.size()),
        tokens.data(), static_cast<int32_t>(tokens.size()), true, true
    );
    if (n_tokens < 0) return allocLlamaCStr("");
    tokens.resize(n_tokens);

    llama_memory_clear(llama_get_memory(g_chat_ctx), true);

    llama_batch batch = llama_batch_get_one(tokens.data(), n_tokens);
    if (llama_decode(g_chat_ctx, batch) != 0) {
        return allocLlamaCStr("");
    }

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler* smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    for (int32_t step = 0; step < max_tokens; ++step) {
        llama_token next_id = llama_sampler_sample(smpl, g_chat_ctx, -1);
        if (llama_vocab_is_eog(vocab, next_id)) break;

        char piece[256];
        int32_t len = llama_token_to_piece(vocab, next_id, piece, sizeof(piece), 0, true);
        if (len > 0) {
            output.append(piece, len);
        }

        // Stop immediately once </tool_call> closes so the silent tool loop intercepts right away
        if (output.find("</tool_call>") != std::string::npos) {
            break;
        }

        llama_batch next_batch = llama_batch_get_one(&next_id, 1);
        if (llama_decode(g_chat_ctx, next_batch) != 0) break;
    }

    llama_sampler_free(smpl);
    return allocLlamaCStr(output);
}

int32_t llama_bridge_encode_colbert(const char* text, float* out_buf, int32_t max_tokens, int32_t dim) {
    std::lock_guard<std::mutex> lock(g_llama_mtx);
    if (!g_colbert_model || !g_colbert_ctx || !text || !out_buf || max_tokens <= 0 || dim <= 0) {
        return 0;
    }

    const llama_vocab* vocab = llama_model_get_vocab(g_colbert_model);
    std::string input(text);

    std::vector<llama_token> tokens(input.size() + 16);
    int32_t n_tokens = llama_tokenize(
        vocab, input.c_str(), static_cast<int32_t>(input.size()),
        tokens.data(), static_cast<int32_t>(tokens.size()), true, true
    );
    if (n_tokens <= 0) return 0;
    if (n_tokens > max_tokens) n_tokens = max_tokens;
    tokens.resize(n_tokens);

    llama_memory_clear(llama_get_memory(g_colbert_ctx), true);

    llama_batch batch = llama_batch_get_one(tokens.data(), n_tokens);
    if (llama_decode(g_colbert_ctx, batch) != 0) {
        return 0;
    }

    const int32_t n_embd = llama_model_n_embd(g_colbert_model);
    const int32_t copy_dim = (n_embd < dim) ? n_embd : dim;

    for (int32_t t = 0; t < n_tokens; ++t) {
        const float* emb = llama_get_embeddings_ith(g_colbert_ctx, t);
        if (!emb) return 0;
        std::memset(out_buf + static_cast<size_t>(t) * dim, 0, static_cast<size_t>(dim) * sizeof(float));
        std::memcpy(out_buf + static_cast<size_t>(t) * dim, emb, static_cast<size_t>(copy_dim) * sizeof(float));
    }

    return n_tokens;
}

void llama_bridge_free_string(char* ptr) {
    if (ptr) std::free(ptr);
}

// --- JNI Exports for Kotlin Co-Pilot ---

JNIEXPORT jboolean JNICALL
Java_com_localvault_nativebridge_LlamaBridge_nativeLoadChat(
    JNIEnv* env, jobject, jstring jPath, jint nCtx, jint nThreads
) {
    const char* path = env->GetStringUTFChars(jPath, nullptr);
    bool ok = llama_bridge_load_chat(path, nCtx, nThreads);
    env->ReleaseStringUTFChars(jPath, path);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_localvault_nativebridge_LlamaBridge_nativeLoadColbert(
    JNIEnv* env, jobject, jstring jPath, jint nThreads
) {
    const char* path = env->GetStringUTFChars(jPath, nullptr);
    bool ok = llama_bridge_load_colbert(path, nThreads);
    env->ReleaseStringUTFChars(jPath, path);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jfloatArray JNICALL
Java_com_localvault_nativebridge_LlamaBridge_nativeEncodeColbert(
    JNIEnv* env, jobject, jstring jText, jint maxTokens, jint dim
) {
    const char* text = env->GetStringUTFChars(jText, nullptr);
    std::vector<float> buf(static_cast<size_t>(maxTokens) * dim, 0.0f);
    int32_t count = llama_bridge_encode_colbert(text, buf.data(), maxTokens, dim);
    env->ReleaseStringUTFChars(jText, text);

    if (count <= 0) return env->NewFloatArray(0);
    jsize totalFloats = static_cast<jsize>(count * dim);
    jfloatArray out = env->NewFloatArray(totalFloats);
    env->SetFloatArrayRegion(out, 0, totalFloats, buf.data());
    return out;
}

} // extern "C"
