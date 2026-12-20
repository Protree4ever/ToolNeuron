package com.dark.tool_neuron.tmp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TmpRouterTest {
    @Test
    fun explicitLore() {
        val result = TmpRouter.route("Put this in the lore: the city of Alder burned in 312", "m1")
        assertEquals(TmpPartition.LORE, result.target)
        assertEquals(WriteMode.APPEND, result.mode)
    }

    @Test
    fun explicitMemory() {
        val result = TmpRouter.route("Remember that I hate cilantro", "m1")
        assertEquals(TmpPartition.MEMORY, result.target)
    }

    @Test
    fun implicitFactGoesToMemory() {
        val result = TmpRouter.route("I live in Pune and I work as a teacher", "m1")
        assertEquals(TmpPartition.MEMORY, result.target)
    }

    @Test
    fun taskGoesToNotesWithPlanning() {
        val result = TmpRouter.route(
            "First research the topic, then write the outline, finally build the slides",
            "m1",
        )
        assertEquals(TmpPartition.NOTES, result.target)
        assertTrue(result.needsPlanning)
    }

    @Test
    fun ambiguousInputIsKept() {
        val result = TmpRouter.route("The weather is nice today", "m1")
        assertEquals(TmpPartition.NOTES, result.target)
        assertFalse(result.needsPlanning)
        assertTrue(result.reason.contains("unrouted"))
    }

    @Test
    fun scaffoldKeepsVerbatimText() {
        val text = "Build me a plan: step 1 do X"
        assertTrue(TmpRouter.taskScaffold(text, 0).contains(text))
    }
}
