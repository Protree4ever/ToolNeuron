package com.dark.tool_neuron.tmp

import java.nio.charset.StandardCharsets

data class TmpQuota(
    val maxPartitionBytes: Long,
    val maxFileBytes: Long,
    val maxWriteBytes: Int,
)

class TmpQuotaExceeded(message: String) : TmpException(message)

data class TmpAuditEvent(
    val at: Long,
    val modelId: String?,
    val action: String,
    val path: String,
    val bytes: Int,
    val hash: String?,
)

fun interface TmpAudit {
    fun record(event: TmpAuditEvent)

    companion object {
        val NONE = TmpAudit { }
    }
}

data class TmpSearchHit(val path: String, val line: Int, val snippet: String)

data class TmpToolSpec(val name: String, val description: String, val parametersJson: String)

/**
 * Model-facing surface over [TmpStore]: quotas, audit and tool specs.
 *
 * `tmp_copy` is deliberately absent from [SPECS] — sharing a 200 MB corpus
 * across models is a user action, not something a model should do silently.
 */
class TmpTools(
    private val store: TmpStore,
    private val audit: TmpAudit = TmpAudit.NONE,
    private val quotas: Map<TmpPartition, TmpQuota> = DEFAULT_QUOTAS,
    private val index: TmpIndex? = null,
    private val maxSearchFiles: Int = 200,
) {
    companion object {
        /** Reserved per-model persona path inside Notes. */
        const val PERSONA_FILE = "_self.md"

        val DEFAULT_QUOTAS: Map<TmpPartition, TmpQuota> = mapOf(
            TmpPartition.MEMORY to TmpQuota(2L * 1024 * 1024, 1L * 1024 * 1024, 256 * 1024),
            TmpPartition.NOTES to TmpQuota(20L * 1024 * 1024, 8L * 1024 * 1024, 512 * 1024),
            TmpPartition.LORE to TmpQuota(200L * 1024 * 1024, 64L * 1024 * 1024, 1024 * 1024),
        )

        val SPECS: List<TmpToolSpec> = listOf(
            TmpToolSpec(
                "tmp_list",
                "List files in a partition.",
                """{"type":"object","properties":{"partition":{"enum":["memory","notes","lore"]}}}""",
            ),
            TmpToolSpec(
                "tmp_read",
                "Read a file range verbatim.",
                """{"type":"object","properties":{"path":{"type":"string"},"offset":{"type":"integer"},"limit":{"type":"integer"}},"required":["path"]}""",
            ),
            TmpToolSpec(
                "tmp_write",
                "Write or append text verbatim.",
                """{"type":"object","properties":{"partition":{"enum":["memory","notes","lore"]},"path":{"type":"string"},"content":{"type":"string"},"mode":{"enum":["replace","append"]}},"required":["partition","path","content"]}""",
            ),
            TmpToolSpec(
                "tmp_search",
                "Search raw text in a partition.",
                """{"type":"object","properties":{"query":{"type":"string"},"partition":{"enum":["memory","notes","lore"]},"limit":{"type":"integer"}},"required":["query","partition"]}""",
            ),
            TmpToolSpec(
                "tmp_stat",
                "File metadata and version history.",
                """{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}""",
            ),
            TmpToolSpec(
                "tmp_pin",
                "Pin a file into the prompt index.",
                """{"type":"object","properties":{"path":{"type":"string"},"mode":{"enum":["always","index","never"]}},"required":["path","mode"]}""",
            ),
            TmpToolSpec(
                "tmp_trash",
                "Soft-delete a file (kept on disk).",
                """{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}""",
            ),
            TmpToolSpec(
                "tmp_recall",
                "Recall verbatim passages from the Memory Path (ColBERT late interaction; " +
                    "keyword fallback). Returns raw text, never summaries.",
                """{"type":"object","properties":{"query":{"type":"string"},"limit":{"type":"integer"}},"required":["query"]}""",
            ),
            TmpToolSpec(
                "tmp_dump",
                "Read every file in the Memory Path verbatim in one call. Refuses rather " +
                    "than truncating when the vault is too large; use tmp_list/tmp_read then.",
                """{"type":"object","properties":{}}""",
            ),
            TmpToolSpec(
                "tmp_self_read",
                "Read this model's current self/persona description.",
                """{"type":"object","properties":{}}""",
            ),
            TmpToolSpec(
                "tmp_self_update",
                "Rewrite this model's self/persona description. There is no size limit; " +
                    "the user can see and revert every version.",
                """{"type":"object","properties":{"content":{"type":"string"},"reason":{"type":"string"}},"required":["content"]}""",
            ),
        )
    }

    fun write(
        partition: TmpPartition,
        modelId: String?,
        relPath: String,
        content: String,
        mode: WriteMode = WriteMode.REPLACE,
    ): TmpEntry {
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        val quota = quotas[partition] ?: throw TmpException("no quota configured for $partition")
        if (bytes.size > quota.maxWriteBytes) {
            throw TmpQuotaExceeded(
                "write of ${bytes.size} bytes exceeds the per-call limit of ${quota.maxWriteBytes}",
            )
        }

        val path = store.logicalPathOf(partition, modelId, relPath)
        val current = store.stat(path)?.size ?: 0L
        val projectedFile = if (mode == WriteMode.APPEND) current + bytes.size else bytes.size.toLong()
        if (projectedFile > quota.maxFileBytes) {
            throw TmpQuotaExceeded("file would be $projectedFile bytes, limit ${quota.maxFileBytes}")
        }
        val projectedPartition = store.usage(partition, modelId) - current + projectedFile
        if (projectedPartition > quota.maxPartitionBytes) {
            throw TmpQuotaExceeded(
                "partition would be $projectedPartition bytes, limit ${quota.maxPartitionBytes}",
            )
        }

        val entry = store.write(partition, modelId, relPath, bytes, mode)
        index?.add(entry.sha256, content)
        audit.record(
            TmpAuditEvent(System.currentTimeMillis(), modelId, "write", entry.path, bytes.size, entry.sha256),
        )
        return entry
    }

    fun read(path: String, offset: Long = 0L, limit: Int = 64 * 1024): String {
        val text = store.readText(path, offset, limit.toLong())
        audit.record(
            TmpAuditEvent(System.currentTimeMillis(), modelOf(path), "read", path, text.length, null),
        )
        return text
    }

    fun list(partition: TmpPartition, modelId: String? = null): List<TmpEntry> {
        val items = store.list(partition, modelId)
        audit.record(
            TmpAuditEvent(System.currentTimeMillis(), modelId, "list", partition.dir, items.size, null),
        )
        return items
    }

    fun stat(path: String): TmpEntry? {
        val entry = store.stat(path)
        audit.record(
            TmpAuditEvent(System.currentTimeMillis(), modelOf(path), "stat", path, 0, entry?.sha256),
        )
        return entry
    }

    fun pin(path: String, mode: PinMode): TmpEntry {
        val entry = store.pin(path, mode)
        audit.record(
            TmpAuditEvent(System.currentTimeMillis(), modelOf(path), "pin", path, 0, entry.sha256),
        )
        return entry
    }

    fun trash(path: String): TmpEntry {
        val entry = store.trash(path)
        audit.record(
            TmpAuditEvent(System.currentTimeMillis(), modelOf(path), "trash", path, 0, entry.sha256),
        )
        return entry
    }

    fun search(
        query: String,
        partition: TmpPartition,
        modelId: String? = null,
        limit: Int = 10,
    ): List<TmpSearchHit> {
        index?.let { idx ->
            val hits = idx.search(query, partition, modelId, limit)
            audit.record(
                TmpAuditEvent(System.currentTimeMillis(), modelId, "search", partition.dir, hits.size, null),
            )
            return hits
        }

        val needle = query.lowercase()
        val hits = ArrayList<TmpSearchHit>(limit)
        var scanned = 0
        for (entry in store.list(partition, modelId)) {
            if (hits.size >= limit || scanned >= maxSearchFiles) break
            scanned++
            val text = String(store.read(entry.path), StandardCharsets.UTF_8)
            var line = 1
            for (current in text.lineSequence()) {
                if (current.lowercase().contains(needle)) {
                    hits.add(TmpSearchHit(entry.path, line, current.trim().take(200)))
                    if (hits.size >= limit) break
                }
                line++
            }
        }
        audit.record(
            TmpAuditEvent(System.currentTimeMillis(), modelId, "search", partition.dir, hits.size, null),
        )
        return hits
    }

    /** User-only; intentionally not part of [SPECS]. */
    fun copyAsUser(
        srcPath: String,
        dstPartition: TmpPartition,
        dstModelId: String?,
        dstRelPath: String,
    ): TmpEntry {
        val entry = store.copy(srcPath, dstPartition, dstModelId, dstRelPath)
        audit.record(
            TmpAuditEvent(System.currentTimeMillis(), dstModelId, "copy-user", entry.path, 0, entry.sha256),
        )
        return entry
    }

    fun usage(partition: TmpPartition, modelId: String? = null): Long = store.usage(partition, modelId)

    fun pathOf(partition: TmpPartition, modelId: String?, relPath: String): String =
        store.logicalPathOf(partition, modelId, relPath)

    fun quotaFor(partition: TmpPartition): TmpQuota? = quotas[partition]

    fun persona(modelId: String): String? {
        val path = pathOf(TmpPartition.NOTES, modelId, PERSONA_FILE)
        return runCatching { read(path, 0L, Int.MAX_VALUE) }.getOrNull()
    }

    fun writePersona(modelId: String, content: String, reason: String?): TmpEntry {
        val entry = write(TmpPartition.NOTES, modelId, PERSONA_FILE, content, WriteMode.REPLACE)
        pin(entry.path, PinMode.ALWAYS)
        audit.record(
            TmpAuditEvent(
                System.currentTimeMillis(), modelId, "self-update", entry.path,
                content.toByteArray(StandardCharsets.UTF_8).size, entry.sha256,
            ),
        )
        return entry
    }

    /** Dispatches a model-issued `tmp_*` call and returns a JSON result. */
    fun execute(name: String, argsJson: String, modelId: String? = null): String = runCatching {
        when (name) {
            "tmp_list" -> {
                val partition = TmpToolJson.partition(argsJson, "partition", TmpPartition.MEMORY)
                val files = list(partition, modelId).joinToString(",") { entryJson(it) }
                """{"files":[$files]}"""
            }
            "tmp_read" -> {
                val path = TmpToolJson.string(argsJson, "path") ?: throw TmpException("path is required")
                val offset = TmpToolJson.int(argsJson, "offset")?.toLong() ?: 0L
                val limit = TmpToolJson.int(argsJson, "limit") ?: 64 * 1024
                """{"path":${TmpToolJson.quote(path)},"content":${TmpToolJson.quote(read(path, offset, limit))}}"""
            }
            "tmp_dump" -> {
                val sb = StringBuilder()
                var total = 0
                val sources = listOf(
                    TmpPartition.MEMORY to null,
                    TmpPartition.NOTES to modelId,
                    TmpPartition.LORE to modelId,
                )
                for ((partition, id) in sources) {
                    for (entry in list(partition, id)) {
                        val text = read(entry.path, 0L, Int.MAX_VALUE)
                        if (total + text.length > 256_000) {
                            throw TmpException("TMP is too large to dump in one call; use tmp_list/tmp_read")
                        }
                        sb.append("<tmp_file path=\"").append(entry.path).append("\">\n")
                        sb.append(text)
                        if (!text.endsWith("\n")) sb.append('\n')
                        sb.append("</tmp_file>\n")
                        total += text.length
                    }
                }
                """{"content":${TmpToolJson.quote(sb.toString())}}"""
            }
            "tmp_write" -> {
                val partition = TmpToolJson.partition(argsJson, "partition", TmpPartition.MEMORY)
                val path = TmpToolJson.string(argsJson, "path") ?: throw TmpException("path is required")
                val content = TmpToolJson.string(argsJson, "content")
                    ?: throw TmpException("content is required")
                val mode = TmpToolJson.writeMode(argsJson, "mode", WriteMode.REPLACE)
                entryJson(write(partition, modelId, path, content, mode))
            }
            "tmp_search" -> {
                val query = TmpToolJson.string(argsJson, "query") ?: throw TmpException("query is required")
                val partition = TmpToolJson.partition(argsJson, "partition", TmpPartition.MEMORY)
                val limit = TmpToolJson.int(argsJson, "limit") ?: 10
                val hits = search(query, partition, modelId, limit).joinToString(",") { hit ->
                    """{"path":${TmpToolJson.quote(hit.path)},"line":${hit.line},"snippet":${TmpToolJson.quote(hit.snippet)}}"""
                }
                """{"hits":[$hits]}"""
            }
            "tmp_stat" -> {
                val path = TmpToolJson.string(argsJson, "path") ?: throw TmpException("path is required")
                val entry = stat(path)
                if (entry == null) """{"found":false}""" else """{"found":true,${entryFields(entry)}}"""
            }
            "tmp_pin" -> {
                val path = TmpToolJson.string(argsJson, "path") ?: throw TmpException("path is required")
                val mode = TmpToolJson.pinMode(argsJson, "mode", PinMode.INDEX)
                entryJson(pin(path, mode))
            }
            "tmp_trash" -> {
                val path = TmpToolJson.string(argsJson, "path") ?: throw TmpException("path is required")
                entryJson(trash(path))
            }
            "tmp_self_read" -> {
                val id = modelId ?: throw TmpException("model id is required")
                """{"content":${TmpToolJson.quote(persona(id) ?: "")}}"""
            }
            "tmp_self_update" -> {
                val id = modelId ?: throw TmpException("model id is required")
                val content = TmpToolJson.string(argsJson, "content")
                    ?: throw TmpException("content is required")
                val reason = TmpToolJson.string(argsJson, "reason")
                entryJson(writePersona(id, content, reason))
            }
            else -> throw TmpException("unknown tool: $name")
        }
    }.getOrElse { """{"error":${TmpToolJson.quote(it.message ?: "tool error")}}""" }

    private fun entryJson(entry: TmpEntry): String = "{${entryFields(entry)}}"

    private fun entryFields(entry: TmpEntry): String =
        "\"path\":" + TmpToolJson.quote(entry.path) +
            ",\"size\":" + entry.size +
            ",\"version\":" + entry.version +
            ",\"pinned\":" + TmpToolJson.quote(entry.pinned.name.lowercase()) +
            ",\"sha256\":" + TmpToolJson.quote(entry.sha256)

    /** Persist the keyword index (call on pause/background). */
    fun flushIndex() {
        index?.save()
    }

    private fun modelOf(path: String): String? {
        if (!path.startsWith("models/")) return null
        return path.removePrefix("models/").substringBefore('/').ifEmpty { null }
    }
}
