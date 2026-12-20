package com.dark.tool_neuron.ctx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefixSafePromptBuilderTest {
    @Test
    fun stripsCompletedThinkingForArchive() {
        assertEquals(
            "answer",
            PrefixSafePromptBuilder.stripCompletedThinkingForArchive("answer  thinkinghidden</think>"),
        )
    }

    @Test
    fun staticSystemKeepsStableOrder() {
        val built = PrefixSafePromptBuilder.buildStaticSystem(
            systemPrompt = "system",
            toolSchemasJson = """{"name":"tmp_read"}""",
            staticBlocks = listOf("<tmp_file>pinned</tmp_file>"),
        )

        assertTrue(built.startsWith("system"))
        assertTrue(built.indexOf("<tools>") < built.indexOf("<tmp_file>"))
        assertTrue(built.endsWith("</tmp_file>"))
    }

    @Test
    fun dynamicTailIsAtTheBottom() {
        val built = PrefixSafePromptBuilder.buildDynamicUserBlock(
            retrievedPassages = listOf("raw passage"),
            tmpContext = "<tmp_index>x</tmp_index>",
            currentUserMessage = "question",
        )

        assertTrue(built.indexOf("<tmp_context>") < built.indexOf("<retrieved_lore>"))
        assertTrue(built.contains("raw passage"))
        assertTrue(built.endsWith("question"))
    }
}
