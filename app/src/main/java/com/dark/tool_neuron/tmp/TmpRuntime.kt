package com.dark.tool_neuron.tmp

import android.content.Context
import com.dark.tool_neuron.colbert.ColbertChunker
import com.dark.tool_neuron.colbert.ColbertIndexStore
import com.dark.tool_neuron.colbert.ColbertRetriever
import com.dark.tool_neuron.colbert.RawChunkRecord
import com.dark.tool_neuron.colbert.Stage1KeywordFilter
import com.dark.tn_security.TnLevel
import com.dark.tn_security.TnModule
import com.dark.tn_security.TnSecurity
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-wide Memory Path. The UI unlocks it; the tool loop consumes it.
 * Keeping one session means a model call and the editor see the same files.
 */
@Singleton
class TmpRuntime @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    val session: TmpSession = TmpSession(
        root = context.filesDir.toPath().resolve("TMP"),
        deriver = Argon2idDeriver(),
        audit = TmpAudit { event ->
            TnSecurity.log(
                level = TnLevel.INFO,
                module = TnModule.TN_APP,
                message = "tmp ${event.action} ${event.path} bytes=${event.bytes}",
                tag = "TMP",
                opId = null,
                file = null,
                line = 0,
                func = null,
            )
        },
    )

    val tools: TmpTools? get() = session.toolsOrNull()

    fun promptBlock(modelId: String?, userMessage: String, budgetTokens: Int = 1200): String =
        session.promptBlock(modelId, userMessage, budgetTokens)

    fun staticPromptBlock(modelId: String?): String = session.staticPromptBlock(modelId)

    fun dynamicPromptBlock(modelId: String?, userMessage: String): String =
        session.dynamicPromptBlock(modelId, userMessage)

    fun persona(modelId: String?): String? = session.persona(modelId)

    /**
     * Persona is a fixed layer, not part of the managed context window: it is
     * always present in the system prompt and is never slid, summarised or
     * truncated by a [com.dark.tool_neuron.ctx.ContextStrategy].
     */
    fun personaPrompt(modelId: String?): String = TmpPersona.wrap(persona(modelId))

    private val colbertModelPath: String? by lazy {
        runCatching {
            val roots = listOfNotNull(
                context.filesDir.resolve("models"),
                context.getExternalFilesDir(null)?.resolve("models"),
                context.filesDir,
            )
            roots.asSequence()
                .flatMap { it.walkTopDown() }
                .firstOrNull {
                    it.isFile && it.name.endsWith(".gguf", true) &&
                        it.name.contains("colbert", ignoreCase = true)
                }?.absolutePath
        }.getOrNull()
    }

    private var colbert: ColbertRetriever? = null
    private var colbertRecords: List<RawChunkRecord>? = null

    /**
     * Two-stage recall: BM25 narrows the vault, ColBERT MaxSim reranks the
     * survivors and returns the raw passages untouched. Falls back to the
     * keyword index when the ColBERT GGUF is not installed.
     */
    fun recall(query: String, modelId: String?, limit: Int = 5): String {
        val tools = tools ?: return """{"error":"memory path is locked"}"""
        val store = session.storeOrNull() ?: return """{"error":"memory path is locked"}"""
        val retriever = colbertModelPath?.let { path ->
            colbert ?: ColbertRetriever(path).also { colbert = it }
        }
        if (retriever == null || !retriever.isAvailable) {
            return keywordRecall(tools, query, modelId, limit)
        }

        val records = colbertRecords ?: buildIndex(store, tools, modelId, retriever).also {
            colbertRecords = it
        }
        if (records.isEmpty()) return keywordRecall(tools, query, modelId, limit)

        val (q, qTokens) = retriever.encodeQuery(query)
            ?: return keywordRecall(tools, query, modelId, limit)
        val filter = Stage1KeywordFilter()
        records.forEach { filter.indexChunk(it.blobHash, it.chunkIndex, it.verbatimText) }
        val byKey = records.associateBy { "${it.blobHash}:${it.chunkIndex}" }
        val hits = filter.getCandidateChunkKeys(query, maxCandidates = 40)
            .mapNotNull { byKey[it] }
            .map { it to retriever.score(q, qTokens, it.vectors) }
            .sortedByDescending { it.second }
            .take(limit)

        val arr = JSONArray()
        hits.forEach { (record, score) ->
            arr.put(JSONObject().apply {
                put("blob", record.blobHash)
                put("chunk", record.chunkIndex)
                put("score", score)
                put("text", record.verbatimText)
            })
        }
        return JSONObject().put("hits", arr).toString()
    }

    private fun buildIndex(
        store: TmpStore,
        tools: TmpTools,
        modelId: String?,
        retriever: ColbertRetriever,
    ): List<RawChunkRecord> {
        val cached = ColbertIndexStore.load(store)
        val out = cached.toMutableList()
        val indexed = cached.mapTo(HashSet()) { it.blobHash }

        val partitions = listOf(
            TmpPartition.MEMORY to null,
            TmpPartition.NOTES to modelId,
            TmpPartition.LORE to modelId,
        )
        for ((partition, id) in partitions) {
            for (entry in tools.list(partition, id)) {
                if (!indexed.add(entry.sha256)) continue
                val text = runCatching { tools.read(entry.path, 0L, Int.MAX_VALUE) }.getOrNull() ?: continue
                ColbertChunker.chunkVerbatim(text).forEachIndexed { index, chunk ->
                    val matrix = retriever.encodeDoc(chunk) ?: return@forEachIndexed
                    out.add(RawChunkRecord(entry.sha256, index, chunk, matrix))
                }
            }
        }
        if (out.size != cached.size) ColbertIndexStore.save(store, out)
        return out
    }

    private fun keywordRecall(
        tools: TmpTools,
        query: String,
        modelId: String?,
        limit: Int,
    ): String {
        val hits = listOf(
            TmpPartition.MEMORY to null,
            TmpPartition.NOTES to modelId,
            TmpPartition.LORE to modelId,
        ).flatMap { (partition, id) -> tools.search(query, partition, id, limit) }
            .take(limit)
        val arr = JSONArray()
        hits.forEach { hit ->
            arr.put(JSONObject().apply {
                put("path", hit.path)
                put("line", hit.line)
                put("snippet", hit.snippet)
            })
        }
        return JSONObject().put("hits", arr).toString()
    }
}
