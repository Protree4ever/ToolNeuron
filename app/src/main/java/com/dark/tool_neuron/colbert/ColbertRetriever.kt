package com.dark.tool_neuron.colbert

import com.dark.tool_neuron.shim.ColbertJni

/**
 * LFM2.5-ColBERT-350M encoder. Loaded lazily and released as soon as a recall
 * finishes if RAM is tight; the stored INT8 matrices are enough to re-score.
 */
class ColbertRetriever(private val modelPath: String) : AutoCloseable {
    private var modelPtr = 0L
    private var ctxPtr = 0L
    private var dims = ColbertQuantizer.DEFAULT_DIMS
    private var loadAttempted = false
    private var loaded = false

    val isAvailable: Boolean get() = ensureLoaded()

    private fun ensureLoaded(): Boolean {
        if (loadAttempted) return loaded
        loadAttempted = true
        return try {
            val ptrs = ColbertJni.nativeInit(modelPath) ?: return false
            modelPtr = ptrs[0]
            ctxPtr = ptrs[1]
            val reported = ColbertJni.nativeEmbeddingDim(modelPtr)
            if (reported > 0) dims = reported
            loaded = true
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun encodeQuery(text: String): Pair<FloatArray, Int>? {
        if (!ensureLoaded()) return null
        val raw = ColbertJni.nativeEncode(modelPtr, ctxPtr, text, true) ?: return null
        return ColbertQuantizer.normalizeQuery(raw, dims)
    }

    fun encodeDoc(text: String): QuantizedTokenMatrix? {
        if (!ensureLoaded()) return null
        val raw = ColbertJni.nativeEncode(modelPtr, ctxPtr, text, false) ?: return null
        return ColbertQuantizer.quantizeDoc(raw, dims)
    }

    fun score(query: FloatArray, qTokens: Int, doc: QuantizedTokenMatrix): Float =
        runCatching {
            ColbertJni.nativeMaxSimInt8(
                query, qTokens, doc.int8Vectors, doc.tokenScales, doc.tokenCount, doc.dims,
            )
        }.getOrElse {
            ColbertMath.maxSimInt8(
                query, qTokens, doc.int8Vectors, doc.tokenScales, doc.tokenCount, doc.dims,
            )
        }

    override fun close() {
        if (loaded) runCatching { ColbertJni.nativeFree(modelPtr, ctxPtr) }
        modelPtr = 0L
        ctxPtr = 0L
        loaded = false
    }
}
