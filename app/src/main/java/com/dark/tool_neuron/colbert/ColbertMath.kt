package com.dark.tool_neuron.colbert

/** Scalar fallback for the NEON MaxSim kernels (used by JVM tests). */
object ColbertMath {

    fun maxSimF32(
        query: FloatArray,
        qTokens: Int,
        doc: FloatArray,
        dTokens: Int,
        dims: Int,
    ): Float {
        if (qTokens <= 0 || dTokens <= 0 || dims <= 0) return 0f
        var total = 0f
        for (i in 0 until qTokens) {
            var best = -1e9f
            for (j in 0 until dTokens) {
                var dot = 0f
                for (d in 0 until dims) {
                    dot += query[i * dims + d] * doc[j * dims + d]
                }
                if (dot > best) best = dot
            }
            total += best
        }
        return total
    }

    fun maxSimInt8(
        query: FloatArray,
        qTokens: Int,
        doc: ByteArray,
        scales: FloatArray,
        dTokens: Int,
        dims: Int,
    ): Float {
        if (qTokens <= 0 || dTokens <= 0 || dims <= 0) return 0f
        var total = 0f
        for (i in 0 until qTokens) {
            var best = -1e9f
            for (j in 0 until dTokens) {
                var dot = 0f
                for (d in 0 until dims) {
                    dot += query[i * dims + d] * doc[j * dims + d].toFloat()
                }
                val sim = dot * scales[j]
                if (sim > best) best = sim
            }
            total += best
        }
        return total
    }
}
