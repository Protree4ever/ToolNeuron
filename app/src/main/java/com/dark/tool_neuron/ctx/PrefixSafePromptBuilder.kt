package com.dark.tool_neuron.ctx

data class ChatTurn(val role: String, val rawContent: String)

/**
 * Keeps the static prefix byte-identical across turns and puts every dynamic
 * piece at the bottom of the current user turn. That is what lets LFM3's
 * hybrid KV / ShortConv prefix cache survive turn after turn.
 */
object PrefixSafePromptBuilder {
    private val THINK_BLOCK_REGEX =
        Regex(" thinking[\\s\\S]*?</think>\\s*", RegexOption.IGNORE_CASE)

    fun stripCompletedThinkingForArchive(assistantOutput: String): String =
        assistantOutput.replace(THINK_BLOCK_REGEX, "").trim()

    /** Static top-of-prompt content. Never put per-turn recall here. */
    fun buildStaticSystem(
        systemPrompt: String,
        toolSchemasJson: String?,
        staticBlocks: List<String>,
    ): String = buildString {
        append(systemPrompt.trim())
        if (!toolSchemasJson.isNullOrBlank()) {
            append("\n\n<tools>\n").append(toolSchemasJson.trim()).append("\n</tools>")
        }
        staticBlocks.filter { it.isNotBlank() }.forEach { block ->
            append("\n\n").append(block.trim())
        }
    }

    /** Dynamic tail for the current user turn only. */
    fun buildDynamicUserBlock(
        retrievedPassages: List<String>,
        tmpContext: String?,
        currentUserMessage: String,
    ): String = buildString {
        if (!tmpContext.isNullOrBlank()) {
            append("<tmp_context>\n").append(tmpContext.trim()).append("\n</tmp_context>\n\n")
        }
        if (retrievedPassages.isNotEmpty()) {
            append("<retrieved_lore>\n")
            retrievedPassages.filter { it.isNotBlank() }.forEach { passage ->
                append(passage).append("\n---\n")
            }
            append("</retrieved_lore>\n\n")
        }
        append(currentUserMessage)
    }
}
