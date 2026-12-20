package com.dark.tool_neuron.ctx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextPolicyTest {
    private val mb = 1024L * 1024

    @Test
    fun headroomDoesNothing() {
        val decision = ContextPolicy.decide(
            usedTokens = 1000,
            contextSize = 4096,
            maxContextSize = 32768,
            freeBytes = 1024 * mb,
            kvBytesPerToken = 65536,
        )
        assertEquals(ContextAction.NONE, decision.action)
        assertEquals(4096, decision.contextSize)
    }

    @Test
    fun growsWhenFullAndRamAllows() {
        val decision = ContextPolicy.decide(
            usedTokens = 4000,
            contextSize = 4096,
            maxContextSize = 32768,
            freeBytes = 2048 * mb,
            kvBytesPerToken = 65536,
        )
        assertEquals(ContextAction.GROW, decision.action)
        assertTrue(decision.contextSize > 4096)
        assertTrue(decision.contextSize <= 32768)
    }

    @Test
    fun blocksWhenNoRam() {
        val decision = ContextPolicy.decide(
            usedTokens = 4000,
            contextSize = 4096,
            maxContextSize = 32768,
            freeBytes = 130 * mb,
            kvBytesPerToken = 65536,
        )
        assertEquals(ContextAction.BLOCK, decision.action)
        assertEquals(4096, decision.contextSize)
    }

    @Test
    fun neverExceedsModelMaximum() {
        val decision = ContextPolicy.decide(
            usedTokens = 32000,
            contextSize = 32768,
            maxContextSize = 32768,
            freeBytes = 8192 * mb,
            kvBytesPerToken = 65536,
        )
        assertEquals(ContextAction.BLOCK, decision.action)
        assertEquals(32768, decision.contextSize)
    }
}
