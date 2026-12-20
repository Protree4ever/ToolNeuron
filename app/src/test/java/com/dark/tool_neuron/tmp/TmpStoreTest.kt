package com.dark.tool_neuron.tmp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path

class TmpStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun root(): Path = folder.newFolder("TMP").toPath()

    @Test
    fun writeReadReopen() {
        val root = root()
        val store = TmpStore.create(root, "pw".toCharArray())
        store.write(TmpPartition.MEMORY, null, "profile.md", "I like tea".toByteArray())
        store.write(TmpPartition.NOTES, "m1", "inbox.md", "note".toByteArray())

        val reopened = TmpStore.open(root, "pw".toCharArray())
        assertEquals("I like tea", reopened.readText("memory/profile.md"))
        assertEquals("note", reopened.readText("models/m1/notes/inbox.md"))
    }

    @Test
    fun appendKeepsHistory() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(TmpPartition.MEMORY, null, "profile.md", "a".toByteArray())
        store.write(TmpPartition.MEMORY, null, "profile.md", "b".toByteArray(), WriteMode.APPEND)

        assertEquals("ab", store.readText("memory/profile.md"))
        assertEquals(2, store.stat("memory/profile.md")!!.version)
    }

    @Test
    fun wrongPasswordRejected() {
        val root = root()
        TmpStore.create(root, "pw".toCharArray())
        try {
            TmpStore.open(root, "bad".toCharArray())
            fail("wrong password accepted")
        } catch (expected: TmpWrongPassword) {
            // expected
        }
    }

    @Test
    fun traversalRejected() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        try {
            store.write(TmpPartition.MEMORY, null, "../escape.md", "x".toByteArray())
            fail("traversal accepted")
        } catch (expected: TmpException) {
            // expected
        }
    }

    @Test
    fun notesArePerModel() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(TmpPartition.NOTES, "m1", "x.md", "one".toByteArray())
        store.write(TmpPartition.NOTES, "m2", "x.md", "two".toByteArray())

        assertEquals(1, store.list(TmpPartition.NOTES, "m1").size)
        assertEquals("two", store.readText("models/m2/notes/x.md"))
    }

    @Test
    fun trashHidesButKeeps() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(TmpPartition.LORE, "m1", "w.md", "lore".toByteArray())
        store.trash("models/m1/lore/w.md")

        assertTrue(store.list(TmpPartition.LORE, "m1").isEmpty())
        assertEquals(1, store.list(TmpPartition.LORE, "m1", includeTrashed = true).size)
        assertEquals("lore", store.readText("models/m1/lore/w.md"))
    }

    @Test
    fun changePassword() {
        val root = root()
        val store = TmpStore.create(root, "pw".toCharArray())
        store.write(TmpPartition.MEMORY, null, "profile.md", "hello".toByteArray())
        store.changePassword("pw".toCharArray(), "new".toCharArray())

        val reopened = TmpStore.open(root, "new".toCharArray())
        assertEquals("hello", reopened.readText("memory/profile.md"))
        try {
            TmpStore.open(root, "pw".toCharArray())
            fail("old password still accepted")
        } catch (expected: TmpWrongPassword) {
            // expected
        }
    }

    @Test
    fun copySharesBlob() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        val data = "lore ".repeat(5000).toByteArray()
        store.write(TmpPartition.LORE, "m1", "w.md", data)
        val before = dirSize(store.root.resolve("blobs"))

        store.copy("models/m1/lore/w.md", TmpPartition.LORE, "m2", "w.md")

        assertEquals(before, dirSize(store.root.resolve("blobs")))
        assertArrayEquals(data, store.read("models/m2/lore/w.md"))
        assertEquals(2, store.blobStats().values.max())
    }

    @Test
    fun editIsCopyOnWrite() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(TmpPartition.LORE, "m1", "w.md", "one".toByteArray())
        store.copy("models/m1/lore/w.md", TmpPartition.LORE, "m2", "w.md")

        store.write(TmpPartition.LORE, "m1", "w.md", "two".toByteArray())

        assertEquals("two", store.readText("models/m1/lore/w.md"))
        assertEquals("one", store.readText("models/m2/lore/w.md"))
        assertEquals(2, store.blobStats().size)
    }

    @Test
    fun historyAndReadVersion() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(TmpPartition.MEMORY, null, "p.md", "v1".toByteArray())
        store.write(TmpPartition.MEMORY, null, "p.md", "v2".toByteArray())
        store.write(TmpPartition.MEMORY, null, "p.md", "v3".toByteArray())

        assertEquals(3, store.history("memory/p.md").size)
        assertEquals("v1", String(store.readVersion("memory/p.md", 1)))
        assertEquals("v2", String(store.readVersion("memory/p.md", 2)))
    }

    @Test
    fun identicalContentStoredOnce() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        val data = "same".repeat(1000).toByteArray()
        store.write(TmpPartition.MEMORY, null, "a.md", data)
        store.write(TmpPartition.MEMORY, null, "b.md", data)

        assertEquals(1, store.blobStats().size)
    }

    @Test
    fun compressionLevelChangesStoredSize() {
        val text = "The quick brown fox jumps over the lazy dog. ".repeat(4000).toByteArray()
        val fastRoot = folder.newFolder("fast").toPath()
        val bestRoot = folder.newFolder("best").toPath()

        TmpStore.create(
            fastRoot, "pw".toCharArray(),
            compressionLevels = mapOf(TmpPartition.MEMORY to 1, TmpPartition.NOTES to 1, TmpPartition.LORE to 1),
        ).write(TmpPartition.LORE, "m", "a.md", text)

        TmpStore.create(
            bestRoot, "pw".toCharArray(),
            compressionLevels = mapOf(TmpPartition.MEMORY to 9, TmpPartition.NOTES to 9, TmpPartition.LORE to 9),
        ).write(TmpPartition.LORE, "m", "a.md", text)

        val fast = dirSize(fastRoot.resolve("blobs"))
        val best = dirSize(bestRoot.resolve("blobs"))
        assertTrue("level 9 ($best) should not be larger than level 1 ($fast)", best <= fast)
    }

    private fun dirSize(path: Path): Long {
        var total = 0L
        val stream = java.nio.file.Files.walk(path)
        try {
            stream.forEach { file ->
                if (java.nio.file.Files.isRegularFile(file)) total += java.nio.file.Files.size(file)
            }
        } finally {
            stream.close()
        }
        return total
    }

    @Test
    fun tocMarksPinned() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(
            TmpPartition.MEMORY, null, "profile.md", "x".toByteArray(),
            pinned = PinMode.ALWAYS,
        )
        assertTrue(store.toc(null).contains("pinned"))
    }
}
