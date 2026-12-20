package com.dark.tool_neuron.tmp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path

class TmpPromptBuilderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun root(): Path = folder.newFolder("TMP").toPath()

    @Test
    fun includesPinnedFileVerbatim() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(
            TmpPartition.MEMORY, null, "profile.md", "I like tea.".toByteArray(),
            pinned = PinMode.ALWAYS,
        )

        val context = TmpPromptBuilder(store).build("m1", "hello")

        assertTrue(context.pinnedBlock.contains("I like tea."))
        assertTrue(context.block.contains("<tmp_file path=\"memory/profile.md\">"))
    }

    @Test
    fun includesRecallHit() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(
            TmpPartition.LORE, "m1", "world.md",
            "The silver key opens the north gate.".toByteArray(),
        )
        val index = TmpIndex(store)
        index.rebuild()

        val context = TmpPromptBuilder(store, index).build("m1", "where is the silver key")

        assertTrue(context.recallBlock.contains("silver key"))
        assertTrue(context.recallBlock.contains("models/m1/lore/world.md"))
    }

    @Test
    fun oversizedPinnedIsOmittedNotTruncated() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(
            TmpPartition.MEMORY, null, "big.md", "x".repeat(10_000).toByteArray(),
            pinned = PinMode.ALWAYS,
        )

        val context = TmpPromptBuilder(store).build(
            "m1", "hi", budgetTokens = 500, pinnedBudgetTokens = 100,
        )

        assertTrue(context.pinnedBlock.contains("tmp_omitted"))
        assertFalse(context.pinnedBlock.contains("xxxx"))
    }

    @Test
    fun tocIncluded() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(TmpPartition.NOTES, "m1", "todo.md", "one".toByteArray())

        val context = TmpPromptBuilder(store).build("m1", "hi")

        assertTrue(context.indexBlock.contains("todo.md"))
    }

    @Test
    fun staticBlockIncludesWholeVault() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(TmpPartition.MEMORY, null, "profile.md", "alpha".toByteArray())
        store.write(TmpPartition.NOTES, "m1", "notes.md", "beta".toByteArray())
        store.write(TmpPartition.LORE, "m1", "world.md", "gamma".toByteArray())

        val static = TmpPromptBuilder(store).buildStatic("m1")

        assertTrue(static.contains("alpha"))
        assertTrue(static.contains("beta"))
        assertTrue(static.contains("gamma"))
        assertTrue(static.contains("<tmp_file path=\"memory/profile.md\">"))
        assertTrue(static.contains("<tmp_file path=\"models/m1/lore/world.md\">"))
    }

    @Test
    fun staticBlockExcludesPersonaDuplicate() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(
            TmpPartition.NOTES, "m1", TmpTools.PERSONA_FILE,
            "PERSONA_ONLY_TOKEN".toByteArray(),
        )

        val static = TmpPromptBuilder(store).buildStatic("m1")

        assertFalse(static.contains("PERSONA_ONLY_TOKEN"))
    }

    @Test
    fun staticBlockMarksOversizeInsteadOfTruncating() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(TmpPartition.MEMORY, null, "big.md", "x".repeat(10_000).toByteArray())

        val static = TmpPromptBuilder(store).buildStatic("m1", maxChars = 100)

        assertTrue(static.contains("tmp_omitted"))
        assertFalse(static.contains("xxxx"))
    }
}
