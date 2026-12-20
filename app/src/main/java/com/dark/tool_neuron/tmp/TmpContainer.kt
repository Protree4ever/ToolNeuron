package com.dark.tool_neuron.tmp

import java.io.ByteArrayOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.SecretKey

/**
 * Chunked, lossless, optionally encrypted container with random access.
 *
 * Compression is DEFLATE, never summarisation: decompressing returns the
 * original bytes exactly. Chunking exists so a 200 MB Lore file can be read at
 * an offset without inflating the whole thing.
 */
object TmpContainer {
    private val MAGIC = byteArrayOf('T'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), 'C'.code.toByte())
    private const val VERSION = 1
    private const val FLAG_ENCRYPTED = 1
    private const val HEADER_BYTES = 22
    private const val INDEX_ENTRY_BYTES = 25
    private const val CODEC_RAW = 0
    private const val CODEC_DEFLATE = 1

    const val DEFAULT_CHUNK_SIZE = 64 * 1024

    private data class Header(
        val chunkSize: Int,
        val chunkCount: Int,
        val plainSize: Long,
        val encrypted: Boolean,
    )

    private data class ChunkMeta(
        val plainLen: Int,
        val storedLen: Int,
        val crc: Int,
        val codec: Int,
        val nonce: ByteArray,
        val payloadOffset: Int,
    )

    fun write(
        plain: ByteArray,
        key: SecretKey?,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
        level: Int = 6,
    ): ByteArray {
        require(chunkSize > 0) { "chunkSize must be positive" }
        val chunkCount = if (plain.isEmpty()) 0 else (plain.size + chunkSize - 1) / chunkSize
        val payloads = ArrayList<ByteArray>(chunkCount)
        val metas = ArrayList<ChunkMeta>(chunkCount)

        var offset = 0
        repeat(chunkCount) {
            val len = minOf(chunkSize, plain.size - offset)
            val chunk = plain.copyOfRange(offset, offset + len)
            offset += len

            val crc = CRC32().apply { update(chunk, 0, chunk.size) }.value.toInt()
            val deflated = deflate(chunk, level)
            val codec = if (deflated.size < chunk.size) CODEC_DEFLATE else CODEC_RAW
            val body = if (codec == CODEC_DEFLATE) deflated else chunk

            val nonce = if (key != null) TmpCrypto.newNonce() else ByteArray(TmpCrypto.NONCE_BYTES)
            val stored = if (key != null) TmpCrypto.encrypt(key, nonce, body) else body

            metas.add(ChunkMeta(len, stored.size, crc, codec, nonce, 0))
            payloads.add(stored)
        }

        var payloadOffset = HEADER_BYTES + metas.size * INDEX_ENTRY_BYTES
        val finalMetas = ArrayList<ChunkMeta>(metas.size)
        for (meta in metas) {
            finalMetas.add(meta.copy(payloadOffset = payloadOffset))
            payloadOffset += meta.storedLen
        }

        val header = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        header.put(MAGIC)
        header.put(VERSION.toByte())
        header.put((if (key != null) FLAG_ENCRYPTED else 0).toByte())
        header.putInt(chunkSize)
        header.putInt(chunkCount)
        header.putLong(plain.size.toLong())

        val out = ByteArrayOutputStream(payloadOffset)
        out.write(header.array())
        for (meta in finalMetas) {
            val entry = ByteBuffer.allocate(INDEX_ENTRY_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            entry.putInt(meta.plainLen)
            entry.putInt(meta.storedLen)
            entry.putInt(meta.crc)
            entry.put(meta.codec.toByte())
            entry.put(meta.nonce)
            out.write(entry.array())
        }
        for (payload in payloads) out.write(payload)
        return out.toByteArray()
    }

    fun readAll(container: ByteArray, key: SecretKey?): ByteArray {
        val header = parseHeader(container, key)
        return assemble(container, header, 0L, header.plainSize, key)
    }

    fun readRange(container: ByteArray, offset: Long, length: Int, key: SecretKey?): ByteArray {
        val header = parseHeader(container, key)
        return assemble(container, header, offset, length.toLong(), key)
    }

    fun size(container: ByteArray, key: SecretKey?): Long = parseHeader(container, key).plainSize

    fun isEncrypted(container: ByteArray): Boolean = parseHeader(container, null, verifyKey = false).encrypted

    fun readAllFromFile(file: Path, key: SecretKey?): ByteArray =
        readRangeFromFile(file, 0L, Long.MAX_VALUE, key)

    fun readRangeFromFile(file: Path, offset: Long, length: Long, key: SecretKey?): ByteArray {
        RandomAccessFile(file.toFile(), "r").use { raf ->
            val headerBytes = ByteArray(HEADER_BYTES)
            raf.readFully(headerBytes)
            val header = parseHeader(headerBytes, key)

            val indexBytes = ByteArray(header.chunkCount * INDEX_ENTRY_BYTES)
            raf.readFully(indexBytes)
            val metas = parseIndex(indexBytes, header)

            return readChunks(header, metas, offset, length, key) { index ->
                val meta = metas[index]
                raf.seek(meta.payloadOffset.toLong())
                val stored = ByteArray(meta.storedLen)
                raf.readFully(stored)
                stored
            }
        }
    }

    fun sizeFromFile(file: Path, key: SecretKey?): Long {
        RandomAccessFile(file.toFile(), "r").use { raf ->
            val headerBytes = ByteArray(HEADER_BYTES)
            raf.readFully(headerBytes)
            return parseHeader(headerBytes, key).plainSize
        }
    }

    private fun assemble(
        container: ByteArray,
        header: Header,
        offset: Long,
        length: Long,
        key: SecretKey?,
    ): ByteArray {
        val indexEnd = HEADER_BYTES + header.chunkCount * INDEX_ENTRY_BYTES
        val metas = parseIndex(container.copyOfRange(HEADER_BYTES, indexEnd), header)
        return readChunks(header, metas, offset, length, key) { index ->
            val meta = metas[index]
            container.copyOfRange(meta.payloadOffset, meta.payloadOffset + meta.storedLen)
        }
    }

    private inline fun readChunks(
        header: Header,
        metas: List<ChunkMeta>,
        offset: Long,
        length: Long,
        key: SecretKey?,
        loadStored: (Int) -> ByteArray,
    ): ByteArray {
        require(offset >= 0) { "negative offset" }
        require(length >= 0) { "negative length" }
        if (length == 0L || header.plainSize == 0L) return ByteArray(0)
        require(offset <= header.plainSize) { "offset beyond end of file" }

        val end = minOf(header.plainSize, offset + length)
        val first = (offset / header.chunkSize).toInt()
        val last = ((end - 1) / header.chunkSize).toInt()
        val out = ByteArrayOutputStream((end - offset).toInt())

        var chunkStart = first.toLong() * header.chunkSize
        for (index in first..last) {
            val plain = decodeChunk(loadStored(index), metas[index], key)
            val from = maxOf(0L, offset - chunkStart).toInt()
            val to = minOf(metas[index].plainLen.toLong(), end - chunkStart).toInt()
            if (to > from) out.write(plain, from, to - from)
            chunkStart += header.chunkSize
        }
        return out.toByteArray()
    }

    private fun decodeChunk(stored: ByteArray, meta: ChunkMeta, key: SecretKey?): ByteArray {
        val body = if (key != null) TmpCrypto.decrypt(key, meta.nonce, stored) else stored
        val plain = if (meta.codec == CODEC_DEFLATE) inflate(body, meta.plainLen) else body
        require(plain.size == meta.plainLen) { "chunk length mismatch" }
        val crc = CRC32().apply { update(plain, 0, plain.size) }.value.toInt()
        require(crc == meta.crc) { "chunk checksum mismatch" }
        return plain
    }

    private fun parseHeader(bytes: ByteArray, key: SecretKey?, verifyKey: Boolean = true): Header {
        require(bytes.size >= HEADER_BYTES) { "container too small" }
        val buf = ByteBuffer.wrap(bytes, 0, HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(4)
        buf.get(magic)
        require(magic.contentEquals(MAGIC)) { "bad container magic" }
        val version = buf.get().toInt() and 0xFF
        require(version == VERSION) { "unsupported container version $version" }
        val flags = buf.get().toInt() and 0xFF
        val chunkSize = buf.int
        val chunkCount = buf.int
        val plainSize = buf.long
        require(chunkSize > 0) { "bad chunk size" }
        require(chunkCount >= 0) { "bad chunk count" }

        val encrypted = (flags and FLAG_ENCRYPTED) != 0
        if (verifyKey) {
            require(encrypted == (key != null)) {
                if (encrypted) "container is encrypted but no key was supplied" else "container is not encrypted"
            }
        }
        return Header(chunkSize, chunkCount, plainSize, encrypted)
    }

    private fun parseIndex(bytes: ByteArray, header: Header): List<ChunkMeta> {
        require(bytes.size >= header.chunkCount * INDEX_ENTRY_BYTES) { "truncated container index" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val metas = ArrayList<ChunkMeta>(header.chunkCount)
        repeat(header.chunkCount) {
            val plainLen = buf.int
            val storedLen = buf.int
            val crc = buf.int
            val codec = buf.get().toInt() and 0xFF
            val nonce = ByteArray(TmpCrypto.NONCE_BYTES)
            buf.get(nonce)
            metas.add(ChunkMeta(plainLen, storedLen, crc, codec, nonce, 0))
        }

        var offset = HEADER_BYTES + header.chunkCount * INDEX_ENTRY_BYTES
        val withOffsets = ArrayList<ChunkMeta>(header.chunkCount)
        for (meta in metas) {
            withOffsets.add(meta.copy(payloadOffset = offset))
            offset += meta.storedLen
        }
        return withOffsets
    }

    private fun deflate(data: ByteArray, level: Int): ByteArray {
        val deflater = Deflater(level, true)
        try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream(data.size / 2 + 32)
            val buffer = ByteArray(8192)
            while (!deflater.finished()) {
                val n = deflater.deflate(buffer)
                if (n > 0) out.write(buffer, 0, n) else break
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(data: ByteArray, expected: Int): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream(expected.coerceAtLeast(64))
            val buffer = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n > 0) {
                    out.write(buffer, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
