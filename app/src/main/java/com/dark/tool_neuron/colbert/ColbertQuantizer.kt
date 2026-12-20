package com.dark.tool_neuron.colbert

import kotlin.math.abs
import kotlin.math.sqrt

object ColbertQuantizer {
    const val DEFAULT_DIMS = 128

    fun normalizeQuery(raw: FloatArray, dims: Int = DEFAULT_DIMS): Pair<FloatArray, Int> {
        require(dims > 0)
        val tokens = raw.size / dims
        val out = FloatArray(tokens * dims)
        for (t in 0 until tokens) {
            val offset = t * dims
            var normSq = 0.0f
            for (d in 0 until dims) {
                val v = raw[offset + d]
                normSq += v * v
            }
            val invNorm = if (normSq > 1e-12f) 1.0f / sqrt(normSq) else 0.0f
            for (d in 0 until dims) out[offset + d] = raw[offset + d] * invNorm
        }
        return out to tokens
    }

    fun quantizeDoc(raw: FloatArray, dims: Int = DEFAULT_DIMS): QuantizedTokenMatrix {
        require(dims > 0)
        val tokens = raw.size / dims
        val int8 = ByteArray(tokens * dims)
        val scales = FloatArray(tokens)

        for (t in 0 until tokens) {
            val offset = t * dims
            var normSq = 0.0f
            for (d in 0 until dims) {
                val v = raw[offset + d]
                normSq += v * v
            }
            val invNorm = if (normSq > 1e-12f) 1.0f / sqrt(normSq) else 0.0f

            var maxAbs = 0.0f
            for (d in 0 until dims) {
                val v = raw[offset + d] * invNorm
                val a = abs(v)
                if (a > maxAbs) maxAbs = a
            }
            val scale = if (maxAbs > 1e-12f) maxAbs / 127.0f else 1.0f
            scales[t] = scale
            val invScale = 1.0f / scale
            for (d in 0 until dims) {
                val q = (raw[offset + d] * invNorm * invScale).toInt().coerceIn(-127, 127)
                int8[offset + d] = q.toByte()
            }
        }
        return QuantizedTokenMatrix(tokens, dims, int8, scales)
    }
}
