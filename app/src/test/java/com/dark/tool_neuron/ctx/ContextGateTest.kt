package com.dark.tool_neuron.ctx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextGateTest {

    @Test
    fun headroomAllowsGeneration() {
        assertEquals(ContextAction.NONE, ContextGate.check(0.5f, 4096, 1L shl 30).action)
    }

    @Test
    fun nearFullBlocksInsteadOfSliding() {
        assertEquals(ContextAction.BLOCK, ContextGate.check(0.9f, 4096, 1L shl 30).action)
    }

    @Test
    fun fullWithNoMemoryBlocksWithExplicitReason() {
        val decision = ContextGate.check(1f, 4096, 0L)

        assertEquals(ContextAction.BLOCK, decision.action)
        assertTrue(decision.reason.contains("truncation is disabled"))
    }

    @Test
    fun policyDefaultsAreFixed() {
        assertTrue(EngineDefaults.SWA_FULL)
        assertTrue(EngineDefaults.NEVER_TRUNCATE)
        assertEquals(false, EngineDefaults.ALLOW_SWA_OVERRIDE)
    }
}
