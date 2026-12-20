package com.dark.tool_neuron.tmp

import java.nio.charset.StandardCharsets

/**
 * Keyword index over blobs. Postings are keyed by content hash, so a blob
 * shared by five models is indexed once.
 *
 * It is a derived structure: deleting it loses nothing, because [rebuild] can
 * always recreate it from the blobs.
 */
class TmpIndex(private val store: TmpStore) {
    private data class Posting(val hash: String, val line: Int)

    private val postings = HashMap<String, MutableSet<Posting>>()
    private var dirty = false

    companion object {
        private const val MAGIC = "TMPI1"
        private const val AUX_NAME = "keywords"
        private const val MIN_TOKEN = 3
        private const val MAX_POSTINGS_PER_TOKEN = 20_000
        private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    }

    fun load(): Boolean {
        val bytes = store.readAux(AUX_NAME) ?: return false
        val lines = String(bytes, StandardCharsets.UTF_8).split('\n')
        if (lines.firstOrNull() != MAGIC) return false

        postings.clear()
        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            val token = line.substring(0, tab)
            val set = postings.getOrPut(token) { HashSet() }
            for (ref in line.substring(tab + 1).split(',')) {
                if (ref.isBlank()) continue
                val colon = ref.lastIndexOf(':')
                if (colon <= 0) continue
                val lineNo = ref.substring(colon + 1).toIntOrNull() ?: continue
                set.add(Posting(ref.substring(0, colon), lineNo))
            }
        }
        dirty = false
        return true
    }

    fun rebuild() {
        postings.clear()
        val hashes = LinkedHashSet<String>()
        for (entry in store.all()) hashes.add(entry.sha256)
        for (hash in hashes) {
            val bytes = store.readBlob(hash) ?: continue
            add(hash, String(bytes, StandardCharsets.UTF_8))
        }
        dirty = true
    }

    fun add(hash: String, text: String) {
        var line = 1
        for (current in text.lineSequence()) {
            for (token in tokens(current)) {
                val set = postings.getOrPut(token) { HashSet() }
                if (set.size < MAX_POSTINGS_PER_TOKEN) set.add(Posting(hash, line))
            }
            line++
        }
        dirty = true
    }

    fun save() {
        val sb = StringBuilder(MAGIC).append('\n')
        for ((token, set) in postings) {
            sb.append(token).append('\t')
            sb.append(set.joinToString(",") { "${it.hash}:${it.line}" })
            sb.append('\n')
        }
        store.writeAux(AUX_NAME, sb.toString().toByteArray(StandardCharsets.UTF_8))
        dirty = false
    }

    fun isDirty(): Boolean = dirty

    fun tokenCount(): Int = postings.size

    fun search(
        query: String,
        partition: TmpPartition,
        modelId: String? = null,
        limit: Int = 10,
    ): List<TmpSearchHit> {
        val queryTokens = tokens(query).toList()
        if (queryTokens.isEmpty()) return emptyList()

        // Stop words ("where", "is") may not be in the corpus; intersect only
        // the tokens the index actually knows about.
        val available = queryTokens.filter { postings.containsKey(it) }
        if (available.isEmpty()) return emptyList()

        var candidates: Set<Posting>? = null
        for (token in available) {
            val set = postings[token] ?: return emptyList()
            candidates = candidates?.intersect(set) ?: set
            if (candidates.isEmpty()) return emptyList()
        }
        val pool = candidates ?: return emptyList()

        val pathsByHash = HashMap<String, MutableList<String>>()
        for (entry in store.list(partition, modelId)) {
            pathsByHash.getOrPut(entry.sha256) { ArrayList() }.add(entry.path)
        }

        val longest = available.maxByOrNull { it.length } ?: return emptyList()
        val hits = ArrayList<TmpSearchHit>(limit)
        for ((hash, refs) in pool.groupBy { it.hash }) {
            val paths = pathsByHash[hash] ?: continue
            val text = store.readBlob(hash)?.toString(StandardCharsets.UTF_8) ?: continue
            val lines = text.lines()
            for (ref in refs.sortedBy { it.line }) {
                val lineText = lines.getOrNull(ref.line - 1) ?: continue
                if (!lineText.lowercase().contains(longest)) continue
                hits.add(TmpSearchHit(paths.first(), ref.line, lineText.trim().take(200)))
                if (hits.size >= limit) return hits
            }
        }
        return hits
    }

    private fun tokens(text: String): Sequence<String> =
        text.lowercase()
            .split(NON_WORD)
            .asSequence()
            .filter { it.length >= MIN_TOKEN }
            .distinct()
}
