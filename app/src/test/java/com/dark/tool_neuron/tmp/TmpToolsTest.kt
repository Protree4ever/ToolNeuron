package com.dark.tool_neuron.tmp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path

class TmpToolsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun root(): Path = folder.newFolder("TMP").toPath()

    private fun smallQuotas() = mapOf(
        TmpPartition.MEMORY to TmpQuota(10_000, 10_000, 100),
        TmpPartition.NOTES to TmpQuota(10_000, 10_000, 100),
        TmpPartition.LORE to TmpQuota(10_000, 10_000, 100),
    )

    @Test
    fun perCallLimitRejected() {
        val tools = TmpTools(TmpStore.create(root(), "pw".toCharArray()), quotas = smallQuotas())
        try {
            tools.write(TmpPartition.MEMORY, null, "p.md", "x".repeat(200))
            fail("oversized call accepted")
        } catch (expected: TmpQuotaExceeded) {
            // expected
        }
    }

    @Test
    fun partitionQuotaRejected() {
        val tools = TmpTools(
            TmpStore.create(root(), "pw".toCharArray()),
            quotas = mapOf(
                TmpPartition.MEMORY to TmpQuota(1_000, 10_000, 10_000),
                TmpPartition.NOTES to TmpQuota(10_000, 10_000, 10_000),
                TmpPartition.LORE to TmpQuota(10_000, 10_000, 10_000),
            ),
        )
        try {
            tools.write(TmpPartition.MEMORY, null, "p.md", "x".repeat(2_000))
            fail("partition quota ignored")
        } catch (expected: TmpQuotaExceeded) {
            // expected
        }
    }

    @Test
    fun auditRecordsWritesAndReads() {
        val events = mutableListOf<TmpAuditEvent>()
        val tools = TmpTools(TmpStore.create(root(), "pw".toCharArray()), TmpAudit { events.add(it) })

        tools.write(TmpPartition.MEMORY, null, "p.md", "hello")
        tools.read("memory/p.md")

        assertTrue(events.any { it.action == "write" })
        assertTrue(events.any { it.action == "read" })
    }

    @Test
    fun searchReturnsRawLine() {
        val tools = TmpTools(TmpStore.create(root(), "pw".toCharArray()))
        tools.write(
            TmpPartition.LORE, "m1", "w.md",
            "line one\nthe silver key is under the bridge\nline three",
        )

        val hits = tools.search("silver key", TmpPartition.LORE, "m1")

        assertEquals(1, hits.size)
        assertEquals(2, hits[0].line)
        assertTrue(hits[0].snippet.contains("silver key"))
    }

    @Test
    fun copyIsNotAModelTool() {
        assertTrue(TmpTools.SPECS.none { it.name == "tmp_copy" })
    }
}
