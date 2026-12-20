package com.dark.tool_neuron.tmp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TmpToolDispatchTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun tools(): TmpTools {
        val store = TmpStore.create(folder.newFolder("TMP").toPath(), "pw".toCharArray())
        val index = TmpIndex(store).also { it.rebuild() }
        return TmpTools(store, index = index)
    }

    @Test
    fun writeThenReadRoundTripsEscapedContent() {
        val tools = tools()
        val written = tools.execute(
            "tmp_write",
            """{"partition":"memory","path":"profile.md","content":"I like \"tea\"\nand coffee"}""",
        )
        assertTrue(written.contains("\"path\":\"memory/profile.md\""))

        val read = tools.execute("tmp_read", """{"path":"memory/profile.md"}""")
        assertTrue(read.contains("""I like \"tea\"\nand coffee"""))
    }

    @Test
    fun listAndStatReportFiles() {
        val tools = tools()
        tools.execute(
            "tmp_write",
            """{"partition":"lore","path":"world.md","content":"the gate"}""",
            modelId = "m1",
        )

        val list = tools.execute("tmp_list", """{"partition":"lore"}""", modelId = "m1")
        assertTrue(list.contains("\"files\":["))
        assertTrue(list.contains("models/m1/lore/world.md"))

        val stat = tools.execute("tmp_stat", """{"path":"models/m1/lore/world.md"}""")
        assertTrue(stat.contains("\"found\":true"))
    }

    @Test
    fun searchReturnsHits() {
        val tools = tools()
        tools.execute(
            "tmp_write",
            """{"partition":"lore","path":"world.md","content":"the silver key"}""",
            modelId = "m1",
        )

        val hits = tools.execute(
            "tmp_search",
            """{"query":"silver key","partition":"lore"}""",
            modelId = "m1",
        )
        assertTrue(hits.contains("\"hits\":["))
        assertTrue(hits.contains("silver key"))
    }

    @Test
    fun unknownToolReturnsError() {
        assertEquals(
            """{"error":"unknown tool: tmp_nope"}""",
            tools().execute("tmp_nope", "{}"),
        )
    }
}
