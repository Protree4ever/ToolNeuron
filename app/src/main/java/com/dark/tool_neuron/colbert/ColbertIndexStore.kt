package com.dark.tool_neuron.colbert

import com.dark.tool_neuron.tmp.TmpStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Persists INT8 token matrices in the encrypted TMP aux area. */
object ColbertIndexStore {
    private const val MAGIC = "CLBT1"
    private const val AUX = "colbert-index"

    fun load(store: TmpStore): List<RawChunkRecord> {
        val bytes = store.readAux(AUX) ?: return emptyList()
        return runCatching {
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                if (input.readUTF() != MAGIC) return emptyList()
                val count = input.readInt()
                val out = ArrayList<RawChunkRecord>(count)
                repeat(count) {
                    val hash = input.readUTF()
                    val chunk = input.readInt()
                    val text = input.readUTF()
                    val tokenCount = input.readInt()
                    val dims = input.readInt()
                    val vecLen = input.readInt()
                    val vectors = ByteArray(vecLen).also { input.readFully(it) }
                    val scaleLen = input.readInt()
                    val scales = FloatArray(scaleLen) { input.readFloat() }
                    out.add(
                        RawChunkRecord(
                            blobHash = hash,
                            chunkIndex = chunk,
                            verbatimText = text,
                            vectors = QuantizedTokenMatrix(tokenCount, dims, vectors, scales),
                        ),
                    )
                }
                out
            }
        }.getOrDefault(emptyList())
    }

    fun save(store: TmpStore, records: List<RawChunkRecord>) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeUTF(MAGIC)
            output.writeInt(records.size)
            for (record in records) {
                output.writeUTF(record.blobHash)
                output.writeInt(record.chunkIndex)
                output.writeUTF(record.verbatimText)
                output.writeInt(record.vectors.tokenCount)
                output.writeInt(record.vectors.dims)
                output.writeInt(record.vectors.int8Vectors.size)
                output.write(record.vectors.int8Vectors)
                output.writeInt(record.vectors.tokenScales.size)
                record.vectors.tokenScales.forEach { output.writeFloat(it) }
            }
        }
        store.writeAux(AUX, bytes.toByteArray())
    }
}
