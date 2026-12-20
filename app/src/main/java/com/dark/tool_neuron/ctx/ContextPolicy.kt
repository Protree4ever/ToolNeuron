package com.dark.tool_neuron.ctx

enum class ContextAction { NONE, GROW, BLOCK }

data class ContextDecision(
    val action: ContextAction,
    val contextSize: Int,
    val reason: String,
)

/**
 * No sliding window, no eviction, no silent truncation.
 *
 * When the context fills, grow it if RAM allows; otherwise stop and tell the
 * user. Tokens are never dropped behind their back. The engine side must also
 * run with `swa_full = true` so architectural sliding-window layers keep a
 * full-size KV cache instead of attending only to their window.
 */
object ContextPolicy {
    /** Grow before the context is completely full so the next turn has room. */
    private const val GROW_THRESHOLD = 0.85

    /** Leave room for the OS and the rest of the process. */
    private const val DEFAULT_SAFETY_BYTES = 128L * 1024 * 1024

    fun decide(
        usedTokens: Int,
        contextSize: Int,
        maxContextSize: Int,
        freeBytes: Long,
        kvBytesPerToken: Long,
        safetyBytes: Long = DEFAULT_SAFETY_BYTES,
    ): ContextDecision {
        require(contextSize > 0) { "contextSize must be positive" }
        require(maxContextSize >= contextSize) { "maxContextSize below current contextSize" }
        require(kvBytesPerToken > 0) { "kvBytesPerToken must be positive" }
        require(usedTokens >= 0) { "usedTokens must be non-negative" }

        if (usedTokens < (contextSize * GROW_THRESHOLD).toInt()) {
            return ContextDecision(ContextAction.NONE, contextSize, "context has headroom")
        }

        val usable = freeBytes - safetyBytes
        if (usable <= 0) {
            return ContextDecision(
                ContextAction.BLOCK,
                contextSize,
                "context is full and free memory is below the safety reserve",
            )
        }

        val ramBound = (usable / kvBytesPerToken).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val target = minOf(maxContextSize, maxOf(contextSize + 1, contextSize * 2), ramBound)
        if (target <= contextSize) {
            return ContextDecision(
                ContextAction.BLOCK,
                contextSize,
                "context is full and there is no RAM for a larger KV cache",
            )
        }
        return ContextDecision(
            ContextAction.GROW,
            target,
            "grew context to $target tokens (model maximum $maxContextSize)",
        )
    }
}
