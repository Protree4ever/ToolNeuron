package com.dark.tool_neuron.ctx

/**
 * Applies [ContextPolicy] to the loaded engine. The legacy engine cannot grow
 * its context after load, so anything above the grow threshold is a hard stop:
 * the user is told instead of the oldest tokens being dropped.
 */
object ContextGate {
    private const val KV_BYTES_PER_TOKEN = 4096L

    fun check(usageFraction: Float, contextSize: Int, freeBytes: Long): ContextDecision {
        val decision = ContextPolicy.decide(
            usedTokens = (usageFraction.coerceIn(0f, 1f) * contextSize).toInt(),
            contextSize = contextSize,
            maxContextSize = contextSize,
            freeBytes = freeBytes,
            kvBytesPerToken = KV_BYTES_PER_TOKEN,
        )
        return if (decision.action == ContextAction.BLOCK) {
            decision.copy(
                reason = "Context is full and truncation is disabled. Start a new chat or raise the context size.",
            )
        } else {
            decision
        }
    }
}
