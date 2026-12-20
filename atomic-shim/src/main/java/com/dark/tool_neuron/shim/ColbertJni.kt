package com.dark.tool_neuron.shim

/**
 * JNI bridge for LFM2.5-ColBERT-350M. The model is a non-causal encoder, so
 * this loads a separate context from the generative engine and returns
 * per-token embeddings (pooling NONE), never a single pooled vector.
 */
object ColbertJni {
    init {
        System.loadLibrary("atomic_shim")
    }

    external fun nativeInit(modelPath: String): LongArray?
    external fun nativeFree(modelPtr: Long, ctxPtr: Long)
    external fun nativeEmbeddingDim(modelPtr: Long): Int
    external fun nativeEncode(
        modelPtr: Long,
        ctxPtr: Long,
        text: String,
        isQuery: Boolean,
    ): FloatArray?

    external fun nativeMaxSimF32(
        query: FloatArray,
        qTokens: Int,
        doc: FloatArray,
        dTokens: Int,
        dims: Int,
    ): Float

    external fun nativeMaxSimInt8(
        query: FloatArray,
        qTokens: Int,
        doc: ByteArray,
        scales: FloatArray,
        dTokens: Int,
        dims: Int,
    ): Float
}
