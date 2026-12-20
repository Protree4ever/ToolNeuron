package com.dark.tool_neuron.ctx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextAssemblerTest {

    private fun turn(index: Int, text: String = "filler") =
        ContextTurn(role = "user", content = "turn $index $text " + "x".repeat(360))

    private fun turns(count: Int) = (0 until count).map { turn(it) }

    @Test
    fun fullKeepsEveryTurn() {
        val result = ContextAssembler.assemble(turns(10), ContextStrategy.FULL, budgetTokens = 100)

        assertEquals(10, result.turns.size)
        assertEquals(0, result.omittedTurns)
        assertEquals(null, result.marker)
    }

    @Test
    fun slidingKeepsRecentTurnsAndMarksOmissions() {
        val result = ContextAssembler.assemble(turns(10), ContextStrategy.SLIDING_WINDOW, budgetTokens = 250)

        assertTrue(result.turns.size in 1..3)
        assertTrue(result.turns.first().content.startsWith("turn 9") || result.turns.size > 1)
        assertTrue(result.omittedTurns > 0)
        assertNotNull(result.marker)
        assertTrue(result.marker!!.contains("sliding_window"))
    }

    @Test
    fun hardTruncateKeepsHeadAndTail() {
        val result = ContextAssembler.assemble(turns(10), ContextStrategy.HARD_TRUNCATE, budgetTokens = 250)

        assertTrue(result.turns.first().content.startsWith("turn 0"))
        assertTrue(result.turns.last().content.startsWith("turn 9"))
        assertTrue(result.omittedTurns > 0)
    }

    @Test
    fun sinkWindowKeepsTheOpeningTurn() {
        val result = ContextAssembler.assemble(turns(10), ContextStrategy.SINK_WINDOW, budgetTokens = 250)

        assertTrue(result.turns.first().content.startsWith("turn 0"))
        assertTrue(result.turns.any { it.content.startsWith("turn 9") })
    }

    @Test
    fun summaryTurnsAreNeverDropped() {
        val summary = ContextTurn("assistant", "summary of the first half", kind = ContextTurnKind.SUMMARY)
        val input = listOf(summary) + turns(10)

        val result = ContextAssembler.assemble(input, ContextStrategy.ROLLING_SUMMARY, budgetTokens = 300)

        assertTrue(result.turns.any { it.kind == ContextTurnKind.SUMMARY })
        assertTrue(result.omittedTurns > 0)
    }

    @Test
    fun retrievalPullsTheRelevantOlderTurn() {
        val input = (0 until 10).map { i ->
            if (i == 1) turn(i, "banana bread recipe") else turn(i)
        }

        val result = ContextAssembler.assemble(
            input,
            ContextStrategy.RETRIEVAL,
            budgetTokens = 300,
            userMessage = "how do I make banana bread?",
        )

        assertTrue(result.turns.any { it.content.contains("banana bread") })
        assertTrue(result.turns.any { it.content.startsWith("turn 9") })
        assertNotNull(result.marker)
    }

    @Test
    fun hybridKeepsSummaryAndRecall() {
        val summary = ContextTurn("assistant", "older summary", kind = ContextTurnKind.SUMMARY)
        val input = listOf(summary) + (0 until 10).map { i ->
            if (i == 1) turn(i, "banana bread recipe") else turn(i)
        }

        val result = ContextAssembler.assemble(
            input,
            ContextStrategy.HYBRID,
            budgetTokens = 300,
            userMessage = "banana bread",
        )

        assertTrue(result.turns.any { it.kind == ContextTurnKind.SUMMARY })
        assertTrue(result.turns.any { it.content.contains("banana bread") })
    }

    @Test
    fun archivedTurnsAreAlwaysExcluded() {
        val archived = ContextTurn("user", "old", archived = true)
        val result = ContextAssembler.assemble(listOf(archived, turn(1)), ContextStrategy.FULL, 1000)

        assertEquals(1, result.turns.size)
    }
}
