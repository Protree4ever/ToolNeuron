package com.dark.tool_neuron.colbert

import kotlin.math.ln

/**
 * Stage 1: cheap BM25 pre-filter. Stage 2 is ColBERT MaxSim over the
 * surviving chunks. Small vaults skip the filter and score everything.
 */
class Stage1KeywordFilter {
    private val invertedIndex = HashMap<String, MutableSet<String>>()
    private val chunkTermCounts = HashMap<String, Int>()
    private val allChunkKeys = LinkedHashSet<String>()

    private fun tokenizeTerms(text: String): List<String> =
        text.lowercase()
            .split(Regex("[^\\p{L}\\p{N}_-]+"))
            .filter { it.length >= 2 }

    fun indexChunk(blobHash: String, chunkIndex: Int, verbatimText: String) {
        val key = "$blobHash:$chunkIndex"
        allChunkKeys.add(key)
        val terms = tokenizeTerms(verbatimText)
        chunkTermCounts[key] = terms.size
        for (term in terms) {
            invertedIndex.getOrPut(term) { HashSet() }.add(key)
        }
    }

    fun removeBlob(blobHash: String) {
        val prefix = "$blobHash:"
        val toRemove = allChunkKeys.filter { it.startsWith(prefix) }
        for (key in toRemove) {
            allChunkKeys.remove(key)
            chunkTermCounts.remove(key)
        }
        invertedIndex.values.forEach { it.removeAll(toRemove.toSet()) }
    }

    fun getCandidateChunkKeys(
        query: String,
        maxCandidates: Int = 40,
        directScanThreshold: Int = 300,
    ): List<String> {
        if (allChunkKeys.size <= directScanThreshold) return allChunkKeys.toList()

        val queryTerms = tokenizeTerms(query)
        if (queryTerms.isEmpty()) return allChunkKeys.take(maxCandidates)

        val totalDocs = allChunkKeys.size.toDouble()
        val avgDocLen = chunkTermCounts.values.average().coerceAtLeast(1.0)
        val scores = HashMap<String, Double>()

        for (term in queryTerms) {
            val postingList = invertedIndex[term] ?: continue
            val df = postingList.size.toDouble()
            val idf = ln(1.0 + (totalDocs - df + 0.5) / (df + 0.5))
            for (docKey in postingList) {
                val docLen = (chunkTermCounts[docKey] ?: 1).toDouble()
                val bm25 = idf * (2.2 / (1.0 + 1.2 * (0.25 + 0.75 * (docLen / avgDocLen))))
                scores[docKey] = (scores[docKey] ?: 0.0) + bm25
            }
        }

        val ranked = scores.entries
            .sortedByDescending { it.value }
            .take(maxCandidates)
            .map { it.key }
            .toMutableList()

        if (ranked.size < maxCandidates) {
            for (key in allChunkKeys.reversed()) {
                if (ranked.size >= maxCandidates) break
                if (key !in scores) ranked.add(key)
            }
        }
        return ranked
    }
}
