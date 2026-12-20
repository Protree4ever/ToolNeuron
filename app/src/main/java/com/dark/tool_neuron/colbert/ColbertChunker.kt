package com.dark.tool_neuron.colbert

/**
 * Splits raw text verbatim. No summarisation, no rewriting; only chunk
 * boundaries. 1 600 chars is roughly 400 tokens, with a 180-char overlap so a
 * fact spanning a boundary survives.
 */
object ColbertChunker {
    fun chunkVerbatim(
        rawText: String,
        maxChars: Int = 1600,
        overlapChars: Int = 180,
    ): List<String> {
        require(maxChars > 0) { "maxChars must be positive" }
        require(overlapChars >= 0 && overlapChars < maxChars) { "overlap must be < maxChars" }
        if (rawText.length <= maxChars) return listOf(rawText)

        val step = maxChars - overlapChars
        val chunks = ArrayList<String>()
        var start = 0
        while (start < rawText.length) {
            val end = minOf(start + maxChars, rawText.length)
            chunks.add(rawText.substring(start, end))
            if (end == rawText.length) break
            start += step
        }
        return chunks
    }
}
