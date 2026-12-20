package com.dark.tool_neuron.colbert

data class QuantizedTokenMatrix(
    val tokenCount: Int,
    val dims: Int,
    val int8Vectors: ByteArray,
    val tokenScales: FloatArray,
)

data class RawChunkRecord(
    val blobHash: String,
    val chunkIndex: Int,
    val verbatimText: String,
    val vectors: QuantizedTokenMatrix,
)

data class ColbertHit(
    val blobHash: String,
    val chunkIndex: Int,
    val text: String,
    val score: Float,
)
