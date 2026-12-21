package com.localvault.nativebridge

object VaultBridge {
    const val FLAG_ACTIVE = 1 shl 0
    const val FLAG_PINNED = 1 shl 1
    const val FLAG_LOCKED = 1 shl 2
    const val FLAG_DELETED = 1 shl 3

    init {
        System.loadLibrary("rust_core")
        System.loadLibrary("zig_core")
        System.loadLibrary("cbvault")
    }

    external fun nativeOpen(path: String, vectorDim: Int = 128): Boolean
    external fun nativeClose()

    external fun nativeAppend(
        title: String,
        body: String,
        embeddings: FloatArray?,
        tokenCount: Int,
        flags: Int = FLAG_ACTIVE
    ): Long

    external fun nativeUpdate(
        oldId: Long,
        title: String,
        body: String,
        embeddings: FloatArray?,
        tokenCount: Int,
        flags: Int = FLAG_ACTIVE
    ): Long

    external fun nativeDelete(entryId: Long): Boolean
    external fun nativeSetFlags(entryId: Long, flags: Int): Boolean
    external fun nativeGetByTitle(title: String): String
    external fun nativeListKeys(): String

    external fun nativeSearchMaxSim(
        queryEmbeddings: FloatArray,
        queryTokens: Int,
        topK: Int = 5
    ): String

    external fun nativeExtractBalancedJson(raw: String): String
    external fun nativeFindToolCall(buffer: ByteArray): Int
}
