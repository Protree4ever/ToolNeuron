package com.dark.tool_neuron.tmp

import java.nio.file.Path

data class TmpUiState(
    val initialized: Boolean = false,
    val unlocked: Boolean = false,
    val partition: TmpPartition = TmpPartition.MEMORY,
    val modelId: String? = null,
    val files: List<TmpEntry> = emptyList(),
    val openPath: String? = null,
    val openContent: String = "",
    val usage: Long = 0L,
    val quota: Long = 0L,
    val searchQuery: String = "",
    val searchResults: List<TmpSearchHit> = emptyList(),
    val persona: String = "",
    val message: String? = null,
)

/**
 * UI-facing state machine, kept free of Android types so it can be tested on
 * the JVM. [com.dark.tool_neuron.viewmodel.TmpViewModel] is a thin wrapper.
 */
class TmpSession(
    private val root: Path,
    private val deriver: TmpKeyDeriver = Pbkdf2Deriver,
    private val audit: TmpAudit = TmpAudit.NONE,
) {
    private var store: TmpStore? = null
    private var tools: TmpTools? = null
    private var index: TmpIndex? = null

    var state: TmpUiState = TmpUiState(initialized = TmpStore.isInitialized(root))
        private set

    fun create(password: CharArray): TmpUiState = runCatching {
        if (TmpStore.isInitialized(root)) throw TmpException("already initialized; unlock instead")
        attach(TmpStore.create(root, password, deriver = deriver))
        state = state.copy(initialized = true, unlocked = true, message = "Memory Path created")
        refresh()
    }.getOrElse { state.copy(message = it.message ?: "Could not create Memory Path") }

    fun unlock(password: CharArray): TmpUiState = runCatching {
        attach(TmpStore.open(root, password, deriver = deriver))
        state = state.copy(unlocked = true, message = "Unlocked")
        refresh()
    }.getOrElse { state.copy(unlocked = false, message = it.message ?: "Wrong password") }

    fun lock(): TmpUiState {
        store = null
        tools = null
        index = null
        state = state.copy(
            unlocked = false,
            files = emptyList(),
            openPath = null,
            openContent = "",
            message = "Locked",
        )
        return state
    }

    fun select(partition: TmpPartition, modelId: String?): TmpUiState {
        state = state.copy(
            partition = partition,
            modelId = modelId,
            openPath = null,
            openContent = "",
            searchQuery = "",
            searchResults = emptyList(),
        )
        return refresh()
    }

    fun open(path: String): TmpUiState = runCatching {
        val t = tools ?: throw TmpException("locked")
        state = state.copy(openPath = path, openContent = t.read(path))
        state
    }.getOrElse { state.copy(message = it.message ?: "Could not open file") }

    fun edit(text: String): TmpUiState {
        state = state.copy(openContent = text)
        return state
    }

    fun save(mode: WriteMode = WriteMode.REPLACE): TmpUiState = runCatching {
        val t = tools ?: throw TmpException("locked")
        val path = state.openPath ?: throw TmpException("no file open")
        val (partition, modelId, rel) = parse(path)
        t.write(partition, modelId, rel, state.openContent, mode)
        state = state.copy(message = "Saved")
        refresh()
    }.getOrElse { state.copy(message = it.message ?: "Save failed") }

    fun newFile(name: String, content: String = ""): TmpUiState = runCatching {
        val t = tools ?: throw TmpException("locked")
        val trimmed = name.trim()
        if (trimmed.isEmpty()) throw TmpException("name is empty")
        val rel = if (trimmed.contains('.')) trimmed else "$trimmed.md"
        t.write(state.partition, state.modelId, rel, content)
        state = state.copy(
            openPath = t.pathOf(state.partition, state.modelId, rel),
            openContent = content,
            message = "Created",
        )
        refresh()
    }.getOrElse { state.copy(message = it.message ?: "Create failed") }

    fun pin(path: String, mode: PinMode): TmpUiState = runCatching {
        val t = tools ?: throw TmpException("locked")
        t.pin(path, mode)
        refresh()
    }.getOrElse { state.copy(message = it.message ?: "Pin failed") }

    fun trash(path: String): TmpUiState = runCatching {
        val t = tools ?: throw TmpException("locked")
        t.trash(path)
        if (state.openPath == path) state = state.copy(openPath = null, openContent = "")
        state = state.copy(message = "Moved to trash")
        refresh()
    }.getOrElse { state.copy(message = it.message ?: "Trash failed") }

    fun copyToModel(srcPath: String, targetModelId: String): TmpUiState = runCatching {
        val t = tools ?: throw TmpException("locked")
        val (partition, _, rel) = parse(srcPath)
        if (partition == TmpPartition.MEMORY) throw TmpException("memory is shared; nothing to copy")
        t.copyAsUser(srcPath, partition, targetModelId, rel)
        state = state.copy(message = "Copied to $targetModelId")
        refresh()
    }.getOrElse { state.copy(message = it.message ?: "Copy failed") }

    fun setModel(modelId: String?): TmpUiState = select(state.partition, modelId)

    fun search(query: String): TmpUiState = runCatching {
        val t = tools ?: throw TmpException("locked")
        state = state.copy(
            searchQuery = query,
            searchResults = t.search(query, state.partition, state.modelId, limit = 20),
        )
        state
    }.getOrElse { state.copy(message = it.message ?: "Search failed") }

    fun clearSearch(): TmpUiState {
        state = state.copy(searchQuery = "", searchResults = emptyList())
        return state
    }

    fun toolsOrNull(): TmpTools? = tools

    fun storeOrNull(): TmpStore? = store

    fun persona(modelId: String?): String? = modelId?.let { tools?.persona(it) }

    fun writePersona(content: String, reason: String? = null): TmpUiState = runCatching {
        val t = tools ?: throw TmpException("locked")
        val id = state.modelId ?: throw TmpException("select a model first")
        t.writePersona(id, content, reason)
        state = state.copy(message = reason?.let { "Persona updated: $it" } ?: "Persona updated")
        refresh()
    }.getOrElse { state.copy(message = it.message ?: "Persona update failed") }

    fun promptBlock(modelId: String?, userMessage: String, budgetTokens: Int = 1200): String {
        val s = store ?: return ""
        return TmpPromptBuilder(s, index).build(modelId, userMessage, budgetTokens).block
    }

    fun staticPromptBlock(modelId: String?): String {
        val s = store ?: return ""
        return TmpPromptBuilder(s, index).buildStatic(modelId)
    }

    fun dynamicPromptBlock(modelId: String?, userMessage: String): String {
        val s = store ?: return ""
        return TmpPromptBuilder(s, index).buildDynamic(modelId, userMessage)
    }

    fun flush() {
        tools?.flushIndex()
    }

    private fun attach(opened: TmpStore) {
        store = opened
        val idx = TmpIndex(opened)
        if (!idx.load()) idx.rebuild()
        index = idx
        tools = TmpTools(opened, audit, index = idx)
    }

    private fun refresh(): TmpUiState {
        val t = tools ?: return state
        state = state.copy(
            files = t.list(state.partition, state.modelId),
            usage = t.usage(state.partition, state.modelId),
            quota = t.quotaFor(state.partition)?.maxPartitionBytes ?: 0L,
            persona = state.modelId?.let { t.persona(it) } ?: "",
        )
        return state
    }

    private fun parse(path: String): Triple<TmpPartition, String?, String> {
        if (path.startsWith("memory/")) {
            return Triple(TmpPartition.MEMORY, null, path.removePrefix("memory/"))
        }
        if (path.startsWith("models/")) {
            val rest = path.removePrefix("models/")
            val model = rest.substringBefore('/')
            val tail = rest.substringAfter('/', "")
            return when {
                tail.startsWith("notes/") ->
                    Triple(TmpPartition.NOTES, model, tail.removePrefix("notes/"))
                tail.startsWith("lore/") ->
                    Triple(TmpPartition.LORE, model, tail.removePrefix("lore/"))
                else -> throw TmpException("unknown path: $path")
            }
        }
        throw TmpException("unknown path: $path")
    }
}
