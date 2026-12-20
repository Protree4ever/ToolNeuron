package com.dark.tool_neuron.tmp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TmpPersonaTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun session(): TmpSession {
        val s = TmpSession(folder.newFolder("TMP").toPath())
        s.create("pw".toCharArray())
        s.select(TmpPartition.NOTES, "m1")
        return s
    }

    @Test
    fun modelWritesAndReadsPersona() {
        val tools = session().toolsOrNull()!!

        val written = tools.execute(
            "tmp_self_update",
            """{"content":"I am terse and concrete.","reason":"learned preference"}""",
            modelId = "m1",
        )
        assertTrue(written.contains("\"path\":\"models/m1/notes/_self.md\""))
        assertEquals("I am terse and concrete.", tools.persona("m1"))

        val read = tools.execute("tmp_self_read", "{}", modelId = "m1")
        assertTrue(read.contains("I am terse and concrete."))
    }

    @Test
    fun personaIsPinnedAndVersioned() {
        val tools = session().toolsOrNull()!!
        tools.writePersona("m1", "v1", null)
        val entry = tools.writePersona("m1", "v2", "second pass")

        assertEquals(PinMode.ALWAYS, entry.pinned)
        assertTrue(entry.version >= 2)
        assertEquals("v2", tools.persona("m1"))
    }

    @Test
    fun sessionWritesPersonaAndKeepsItVisible() {
        val s = session()
        val state = s.writePersona("I answer in bullet points.", "style")

        assertEquals("I answer in bullet points.", state.persona)
        assertTrue(state.message?.contains("Persona updated") == true)
    }

    @Test
    fun personaHasNoSizeCap() {
        val tools = session().toolsOrNull()!!
        val long = "x".repeat(100_000)

        tools.writePersona("m1", long, "stress")

        assertEquals(100_000, tools.persona("m1")?.length)
    }

    @Test
    fun wrapperIsSeparateFromContextStrategies() {
        assertEquals("", TmpPersona.wrap(null))
        assertEquals("", TmpPersona.wrap("  "))
        assertEquals("<self>\nI am me.\n</self>", TmpPersona.wrap("I am me."))
    }
}
