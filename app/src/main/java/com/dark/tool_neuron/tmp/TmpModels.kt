package com.dark.tool_neuron.tmp

/** The three TMP partitions. Memory is shared; Notes and Lore are per-model. */
enum class TmpPartition(val dir: String, val shared: Boolean) {
    MEMORY("memory", true),
    NOTES("notes", false),
    LORE("lore", false),
}

enum class PinMode { ALWAYS, INDEX, NEVER }

enum class WriteMode { REPLACE, APPEND }

/** One immutable content version. */
data class VersionRef(val hash: String, val timestamp: Long)

/** One logical file tracked by the manifest. Paths are logical, never filesystem paths. */
data class TmpEntry(
    val path: String,
    val partition: TmpPartition,
    val modelId: String?,
    val version: Int,
    val size: Long,
    val sha256: String,
    val pinned: PinMode,
    val created: Long,
    val updated: Long,
    val trashed: Boolean = false,
    val history: List<VersionRef> = emptyList(),
)

/** Routing outcome for a piece of user input. */
data class RouteResult(
    val target: TmpPartition,
    val relPath: String,
    val mode: WriteMode,
    val reason: String,
    val confidence: Double,
    /** True when the caller should run a planning turn that turns the verbatim task into steps. */
    val needsPlanning: Boolean = false,
)

open class TmpException(message: String, cause: Throwable? = null) : Exception(message, cause)

class TmpWrongPassword : TmpException("wrong password or corrupted TMP header")
