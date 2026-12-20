package com.dark.tool_neuron.tmp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path

class TmpSessionTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun root(): Path = folder.newFolder("TMP").toPath()

    @Test
    fun createWriteRead() {
        val session = TmpSession(root())
        var state = session.create("pw".toCharArray())
        assertTrue(state.unlocked)

        state = session.newFile("profile")
        assertEquals("memory/profile.md", state.openPath)

        session.edit("I like tea")
        state = session.save()
        assertEquals("I like tea", state.openContent)

        state = session.open("memory/profile.md")
        assertEquals("I like tea", state.openContent)
    }

    @Test
    fun lockAndUnlock() {
        val session = TmpSession(root())
        session.create("pw".toCharArray())
        session.newFile("p")
        session.edit("x")
        session.save()

        assertFalse(session.lock().unlocked)
        assertFalse(session.unlock("bad".toCharArray()).unlocked)

        val state = session.unlock("pw".toCharArray())
        assertTrue(state.unlocked)
        assertEquals("x", session.open("memory/p.md").openContent)
    }

    @Test
    fun notesArePerModel() {
        val session = TmpSession(root())
        session.create("pw".toCharArray())

        session.select(TmpPartition.NOTES, "m1")
        session.newFile("todo", "one")

        assertTrue(session.select(TmpPartition.NOTES, "m2").files.isEmpty())
        assertEquals(1, session.select(TmpPartition.NOTES, "m1").files.size)
    }

    @Test
    fun copyToModelSharesContent() {
        val session = TmpSession(root())
        session.create("pw".toCharArray())
        session.select(TmpPartition.LORE, "m1")
        session.newFile("world", "the gate")

        session.copyToModel("models/m1/lore/world.md", "m2")

        assertEquals(1, session.select(TmpPartition.LORE, "m2").files.size)
        assertEquals("the gate", session.open("models/m2/lore/world.md").openContent)
    }

    @Test
    fun searchFindsCurrentPartition() {
        val session = TmpSession(root())
        session.create("pw".toCharArray())
        session.select(TmpPartition.LORE, "m1")
        session.newFile("world", "the silver key")

        val state = session.search("silver key")

        assertEquals(1, state.searchResults.size)
        assertEquals("models/m1/lore/world.md", state.searchResults[0].path)
    }

    @Test
    fun memoryCannotBeCopied() {
        val session = TmpSession(root())
        session.create("pw".toCharArray())
        session.newFile("p", "x")

        val state = session.copyToModel("memory/p.md", "m1")

        assertTrue(state.message?.contains("shared") == true)
    }

    @Test
    fun trashHidesFile() {
        val session = TmpSession(root())
        session.create("pw".toCharArray())
        session.newFile("p", "x")

        assertTrue(session.trash("memory/p.md").files.isEmpty())
    }
}
