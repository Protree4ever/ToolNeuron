package com.dark.tool_neuron.colbert

import com.dark.tool_neuron.tmp.TmpStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ColbertPipelineTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun chunkerCoversEverythingWithOverlap() {
        val text = (1..400).joinToString(" ") { "word$it" }

        val chunks = ColbertChunker.chunkVerbatim(text, maxChars = 200, overlapChars = 40)

        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 200 })
        assertTrue(chunks.first().startsWith("word1"))
        assertTrue(chunks.last().endsWith("word400"))
        assertEquals(chunks[0].takeLast(40), chunks[1].take(40))
    }

    @Test
    fun quantizerNormalizesAndQuantizesPerToken() {
        val raw = floatArrayOf(3f, 4f, 0f, 5f)

        val matrix = ColbertQuantizer.quantizeDoc(raw, dims = 2)

        assertEquals(2, matrix.tokenCount)
        assertEquals(2, matrix.dims)
        assertEquals(0.8f / 127f, matrix.tokenScales[0], 1e-6f)
        assertEquals(1.0f / 127f, matrix.tokenScales[1], 1e-6f)
        assertTrue(matrix.int8Vectors[0] > 90)
        assertTrue(matrix.int8Vectors[1] > 100)
    }

    @Test
    fun queryNormalizationIsUnitLength() {
        val (query, tokens) = ColbertQuantizer.normalizeQuery(floatArrayOf(3f, 4f), dims = 2)

        assertEquals(1, tokens)
        assertEquals(0.6f, query[0], 1e-6f)
        assertEquals(0.8f, query[1], 1e-6f)
    }

    @Test
    fun maxSimUsesTheBestDocumentTokenPerQueryToken() {
        val query = floatArrayOf(1f, 0f)
        val doc = floatArrayOf(1f, 0f, 0f, 1f)

        assertEquals(1f, ColbertMath.maxSimF32(query, 1, doc, 2, 2), 1e-6f)
    }

    @Test
    fun maxSimInt8MatchesF32WithinQuantizationError() {
        val query = floatArrayOf(1f, 0f)
        val doc = floatArrayOf(1f, 0f, 0f, 1f)
        val matrix = ColbertQuantizer.quantizeDoc(doc, dims = 2)

        val score = ColbertMath.maxSimInt8(
            query, 1, matrix.int8Vectors, matrix.tokenScales, matrix.tokenCount, matrix.dims,
        )

        assertTrue(score in 0.98f..1.01f)
    }

    @Test
    fun bm25RanksTheRelevantChunkFirst() {
        val filter = Stage1KeywordFilter()
        filter.indexChunk("a", 0, "banana bread recipe with flour")
        filter.indexChunk("b", 1, "engine oil change interval")

        val keys = filter.getCandidateChunkKeys(
            "banana bread", maxCandidates = 2, directScanThreshold = 0,
        )

        assertEquals("a:0", keys.first())
    }

    @Test
    fun indexStoreRoundTripsThroughEncryptedAux() {
        val store = TmpStore.create(folder.newFolder("TMP").toPath(), "pw".toCharArray())
        val record = RawChunkRecord(
            blobHash = "hash",
            chunkIndex = 0,
            verbatimText = "raw passage",
            vectors = QuantizedTokenMatrix(1, 2, byteArrayOf(1, 2), floatArrayOf(0.5f)),
        )

        ColbertIndexStore.save(store, listOf(record))
        val loaded = ColbertIndexStore.load(store)

        assertEquals(1, loaded.size)
        assertEquals("raw passage", loaded[0].verbatimText)
        assertArrayEquals(byteArrayOf(1, 2), loaded[0].vectors.int8Vectors)
    }
}
