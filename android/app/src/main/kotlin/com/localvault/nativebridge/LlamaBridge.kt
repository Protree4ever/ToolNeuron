package com.localvault.nativebridge

object LlamaBridge {
    init {
        System.loadLibrary("llama_bridge")
    }

    external fun nativeLoadChat(modelPath: String, nCtx: Int = 4096, nThreads: Int = 4): Boolean
    external fun nativeLoadColbert(modelPath: String, nThreads: Int = 4): Boolean
    external fun nativeEncodeColbert(text: String, maxTokens: Int = 256, dim: Int = 128): FloatArray
}
