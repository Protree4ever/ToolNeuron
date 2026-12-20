package com.dark.tool_neuron.tmp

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
    fun tocMarksPinned() {
        val store = TmpStore.create(root(), "pw".toCharArray())
        store.write(
            TmpPartition.MEMORY, null, "profile.md", "x".toByteArray(),
            pinned = PinMode.ALWAYS,
        )
        assertTrue(store.toc(null).contains("pinned"))
    }
}
