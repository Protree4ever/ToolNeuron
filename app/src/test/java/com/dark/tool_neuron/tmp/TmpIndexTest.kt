package com.dark.tool_neuron.tmp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path

class TmpIndexTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun root(): Path = folder.newFolder("TMP").toPath()

    @Test
    fun findsLine() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(
            TmpPartition.LORE, "m1", "w.md",
            "alpha\nbeta silver key\ngamma".toByteArray(),
        )
        val index = TmpIndex(store)
        index.rebuild()

        val hits = index.search("silver key", TmpPartition.LORE, "m1")

        assertEquals(1, hits.size)
        assertEquals(2, hits[0].line)
    }

    @Test
    fun saveAndLoad() {
        val root = root()
        val store = TmpStore.create(root, "pw".toCharArray())
        store.write(TmpPartition.LORE, "m1", "w.md", "the silver key".toByteArray())
        val index = TmpIndex(store)
        index.rebuild()
        index.save()

        val reopened = TmpStore.open(root, "pw".toCharArray())
        val loaded = TmpIndex(reopened)

        assertTrue(loaded.load())
        assertEquals(1, loaded.search("silver", TmpPartition.LORE, "m1").size)
    }

    @Test
    fun sharedBlobIsSearchableFromBothModels() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(TmpPartition.LORE, "m1", "w.md", "shared text".toByteArray())
        store.copy("models/m1/lore/w.md", TmpPartition.LORE, "m2", "w.md")

        val index = TmpIndex(store)
        index.rebuild()

        assertEquals(1, index.search("shared", TmpPartition.LORE, "m1").size)
        assertEquals(1, index.search("shared", TmpPartition.LORE, "m2").size)
    }
}
