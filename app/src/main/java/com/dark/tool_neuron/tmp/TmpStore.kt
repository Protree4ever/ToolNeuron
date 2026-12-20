package com.dark.tool_neuron.tmp

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import javax.crypto.SecretKey

/**
 * The Memory Path: one encrypted root, three partitions, content-addressed
 * history.
 *
 * Layout:
 *   TMP/header              salt + KDF iterations (plaintext)
 *   TMP/manifest.tmpc       encrypted index: path -> [content hash per version]
 *   TMP/blobs/<sha256>.tmpc one encrypted, chunk-compressed blob per unique content
 *
 * Logical paths:
 *   memory/<rel>                  shared
 *   models/<modelId>/notes/<rel>  per model
 *   models/<modelId>/lore/<rel>   per model
 *
 * Nothing is ever deleted. Identical content is stored once, so copying lore
 * to another model costs a manifest line, and editing one copy never touches
 * the other.
 */
class TmpStore private constructor(
    val root: Path,
    private var key: SecretKey,
    private var salt: ByteArray,
    private var iterations: Int,
    private val chunkSize: Int,
    private val deriver: TmpKeyDeriver,
    private val compressionLevels: Map<TmpPartition, Int>,
) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, TmpEntry>()

    companion object {
        private const val HEADER_FILE = "header"
        private const val MANIFEST_FILE = "manifest.tmpc"
        private val HEADER_MAGIC = byteArrayOf('T'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), 'H'.code.toByte())
        private const val HEADER_VERSION = 1
        private const val HEADER_BYTES = 4 + 1 + 4 + TmpCrypto.SALT_BYTES
        private const val MANIFEST_MAGIC = "TMPM2"
        private const val LEGACY_MANIFEST_MAGIC = "TMPM1"

        /** Per-partition DEFLATE levels: Memory/Notes 7, Lore 9 (smallest, slower). */
        val DEFAULT_LEVELS: Map<TmpPartition, Int> = mapOf(
            TmpPartition.MEMORY to 7,
            TmpPartition.NOTES to 7,
            TmpPartition.LORE to 9,
        )

        fun isInitialized(root: Path): Boolean = Files.exists(root.resolve(HEADER_FILE))

        fun create(
            root: Path,
            password: CharArray,
            chunkSize: Int = TmpContainer.DEFAULT_CHUNK_SIZE,
            iterations: Int = TmpCrypto.DEFAULT_ITERATIONS,
            deriver: TmpKeyDeriver = Pbkdf2Deriver,
            compressionLevels: Map<TmpPartition, Int> = DEFAULT_LEVELS,
        ): TmpStore {
            Files.createDirectories(root.resolve("blobs"))
            val salt = TmpCrypto.newSalt()
            val key = TmpCrypto.deriveKey(password, salt, iterations, deriver)
            val store = TmpStore(root, key, salt, iterations, chunkSize, deriver, compressionLevels)
            store.writeHeader()
            store.persistManifest()
            return store
        }

        fun open(
            root: Path,
            password: CharArray,
            deriver: TmpKeyDeriver = Pbkdf2Deriver,
            compressionLevels: Map<TmpPartition, Int> = DEFAULT_LEVELS,
        ): TmpStore {
            val headerPath = root.resolve(HEADER_FILE)
            if (!Files.exists(headerPath)) throw TmpException("TMP is not initialized at $root")
            val bytes = Files.readAllBytes(headerPath)
            if (bytes.size < HEADER_BYTES) throw TmpException("truncated TMP header")
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4)
            buf.get(magic)
            if (!magic.contentEquals(HEADER_MAGIC)) throw TmpException("bad TMP header magic")
            val version = buf.get().toInt() and 0xFF
            if (version != HEADER_VERSION) throw TmpException("unsupported TMP header version $version")
            val iterations = buf.int
            val salt = ByteArray(TmpCrypto.SALT_BYTES)
            buf.get(salt)

            val key = TmpCrypto.deriveKey(password, salt, iterations, deriver)
            val store = TmpStore(root, key, salt, iterations, TmpContainer.DEFAULT_CHUNK_SIZE, deriver, compressionLevels)
            store.loadManifest()
            return store
        }
    }

    fun write(
        partition: TmpPartition,
        modelId: String?,
        relPath: String,
        text: ByteArray,
        mode: WriteMode = WriteMode.REPLACE,
        pinned: PinMode? = null,
    ): TmpEntry = synchronized(lock) {
        val path = logicalPath(partition, modelId, relPath)
        val existing = entries[path]
        val payload = if (mode == WriteMode.APPEND && existing != null) {
            readInternal(existing) + text
        } else {
            text
        }

        val hash = TmpCrypto.sha256Hex(payload)
        ensureBlob(hash, payload, compressionLevels[partition] ?: 6)

        val now = System.currentTimeMillis()
        val history = (existing?.history ?: emptyList()) + VersionRef(hash, now)
        val entry = TmpEntry(
            path = path,
            partition = partition,
            modelId = if (partition.shared) null else modelId,
            version = history.size,
            size = payload.size.toLong(),
            sha256 = hash,
            pinned = pinned ?: existing?.pinned ?: PinMode.INDEX,
            created = existing?.created ?: now,
            updated = now,
            trashed = false,
            history = history,
        )
        entries[path] = entry
        persistManifest()
        entry
    }

    fun read(
        path: String,
        offset: Long = 0L,
        length: Long = Long.MAX_VALUE,
        version: Int? = null,
    ): ByteArray = synchronized(lock) {
        val entry = entries[path] ?: throw TmpException("no such file: $path")
        val hash = if (version == null) {
            entry.sha256
        } else {
            entry.history.getOrNull(version - 1)?.hash
                ?: throw TmpException("no version $version for $path")
        }
        TmpContainer.readRangeFromFile(blobPath(hash), offset, length, key)
    }

    fun readText(path: String, offset: Long = 0L, length: Long = Long.MAX_VALUE): String =
        String(read(path, offset, length), StandardCharsets.UTF_8)

    fun readVersion(path: String, version: Int): ByteArray = read(path, version = version)

    fun history(path: String): List<VersionRef> = synchronized(lock) {
        entries[path]?.history ?: throw TmpException("no such file: $path")
    }

    /**
     * User-only: shares every blob with the source. Zero bytes are written.
     */
    fun copy(
        srcPath: String,
        dstPartition: TmpPartition,
        dstModelId: String?,
        dstRelPath: String,
    ): TmpEntry = synchronized(lock) {
        val src = entries[srcPath] ?: throw TmpException("no such file: $srcPath")
        val dstPath = logicalPath(dstPartition, dstModelId, dstRelPath)
        val now = System.currentTimeMillis()
        val entry = src.copy(
            path = dstPath,
            partition = dstPartition,
            modelId = if (dstPartition.shared) null else dstModelId,
            pinned = PinMode.INDEX,
            created = now,
            updated = now,
            trashed = false,
        )
        entries[dstPath] = entry
        persistManifest()
        entry
    }

    /** Resolves a logical path without writing anything (used by quota checks). */
    fun logicalPathOf(partition: TmpPartition, modelId: String?, relPath: String): String =
        logicalPath(partition, modelId, relPath)

    fun stat(path: String): TmpEntry? = synchronized(lock) { entries[path] }

    fun exists(path: String): Boolean = synchronized(lock) { entries.containsKey(path) }

    fun list(
        partition: TmpPartition,
        modelId: String? = null,
        includeTrashed: Boolean = false,
    ): List<TmpEntry> = synchronized(lock) {
        entries.values
            .filter { it.partition == partition }
            .filter { partition.shared || it.modelId == modelId }
            .filter { includeTrashed || !it.trashed }
            .sortedBy { it.path }
    }

    fun all(): List<TmpEntry> = synchronized(lock) { entries.values.sortedBy { it.path } }

    /** Logical bytes used by current versions, for quota checks. */
    fun usage(partition: TmpPartition, modelId: String? = null): Long = synchronized(lock) {
        entries.values
            .filter { it.partition == partition }
            .filter { partition.shared || it.modelId == modelId }
            .sumOf { it.size }
    }

    /** hash -> number of manifest entries referencing it. */
    fun blobStats(): Map<String, Int> = synchronized(lock) {
        val counts = HashMap<String, Int>()
        for (entry in entries.values) {
            for (ref in entry.history) counts[ref.hash] = (counts[ref.hash] ?: 0) + 1
        }
        counts
    }

    fun pin(path: String, mode: PinMode): TmpEntry = synchronized(lock) {
        val entry = entries[path] ?: throw TmpException("no such file: $path")
        val updated = entry.copy(pinned = mode, updated = System.currentTimeMillis())
        entries[path] = updated
        persistManifest()
        updated
    }

    /** Soft delete. The file, its history and every blob stay on disk. */
    fun trash(path: String): TmpEntry = synchronized(lock) {
        val entry = entries[path] ?: throw TmpException("no such file: $path")
        val updated = entry.copy(trashed = true, updated = System.currentTimeMillis())
        entries[path] = updated
        persistManifest()
        updated
    }

    fun toc(modelId: String? = null, maxPerPartition: Int = 100): String = synchronized(lock) {
        val sb = StringBuilder()
        for (partition in TmpPartition.entries) {
            val items = list(partition, modelId).take(maxPerPartition)
            if (items.isEmpty()) continue
            sb.append(partition.name.lowercase()).append(":\n")
            for (entry in items) {
                sb.append("  ")
                    .append(entry.path.substringAfterLast('/'))
                    .append(" (").append(entry.size).append(" B")
                    .append(if (entry.pinned == PinMode.ALWAYS) ", pinned" else "")
                    .append(")\n")
            }
        }
        return sb.toString()
    }

    /** Re-encrypts every unique blob with a new password. */
    fun changePassword(oldPassword: CharArray, newPassword: CharArray) {
        synchronized(lock) {
            val oldKey = TmpCrypto.deriveKey(oldPassword, salt, iterations, deriver)
            try {
                TmpContainer.readAll(Files.readAllBytes(root.resolve(MANIFEST_FILE)), oldKey)
            } catch (e: Exception) {
                throw TmpWrongPassword()
            }

            val newSalt = TmpCrypto.newSalt()
            val newKey = TmpCrypto.deriveKey(newPassword, newSalt, iterations, deriver)
            val unique = entries.values.flatMap { it.history }.map { it.hash }.toSet()
            for (hash in unique) {
                val file = blobPath(hash)
                if (!Files.exists(file)) continue
                val plain = TmpContainer.readAllFromFile(file, key)
                writeAtomic(file, TmpContainer.write(plain, newKey, chunkSize, 6))
            }
            val indexDir = root.resolve("index")
            if (Files.isDirectory(indexDir)) {
                val files = ArrayList<Path>()
                val stream = Files.list(indexDir)
                try {
                    stream.forEach { if (it.fileName.toString().endsWith(".tmpc")) files.add(it) }
                } finally {
                    stream.close()
                }
                for (file in files) {
                    val plain = TmpContainer.readAllFromFile(file, key)
                    writeAtomic(file, TmpContainer.write(plain, newKey, chunkSize, 6))
                }
            }
            key = newKey
            salt = newSalt
            writeHeader()
            persistManifest()
        }
    }

    fun readBlob(hash: String): ByteArray? = synchronized(lock) {
        val file = blobPath(hash)
        if (!Files.exists(file)) null else TmpContainer.readAllFromFile(file, key)
    }

    /** Encrypted auxiliary data (search index). */
    fun writeAux(name: String, bytes: ByteArray) {
        if (name.contains('/') || name.contains('\\')) throw TmpException("bad aux name")
        synchronized(lock) {
            writeAtomic(
                root.resolve("index").resolve("$name.tmpc"),
                TmpContainer.write(bytes, key, chunkSize, 6),
            )
        }
    }

    fun readAux(name: String): ByteArray? = synchronized(lock) {
        if (name.contains('/') || name.contains('\\')) throw TmpException("bad aux name")
        val file = root.resolve("index").resolve("$name.tmpc")
        if (!Files.exists(file)) null else TmpContainer.readAllFromFile(file, key)
    }

    private fun blobPath(hash: String): Path = root.resolve("blobs").resolve("$hash.tmpc")

    private fun readInternal(entry: TmpEntry): ByteArray =
        TmpContainer.readAllFromFile(blobPath(entry.sha256), key)

    private fun ensureBlob(hash: String, payload: ByteArray, level: Int) {
        val file = blobPath(hash)
        if (Files.exists(file)) return
        Files.createDirectories(file.parent)
        writeAtomic(file, TmpContainer.write(payload, key, chunkSize, level))
    }

    private fun logicalPath(partition: TmpPartition, modelId: String?, relPath: String): String {
        val rel = normalizeRel(relPath)
        if (partition.shared) return "${partition.dir}/$rel"
        val model = modelId?.trim().orEmpty()
        if (model.isEmpty()) throw TmpException("modelId is required for ${partition.name}")
        return "models/$model/${partition.dir}/$rel"
    }

    private fun normalizeRel(relPath: String): String {
        val normalized = relPath.replace('\\', '/').trim()
        if (normalized.isEmpty()) throw TmpException("empty path")
        if (normalized.startsWith("/")) throw TmpException("absolute paths are not allowed")
        if (normalized.contains('\u0000')) throw TmpException("NUL byte in path")
        val parts = normalized.split('/').filter { it.isNotEmpty() }
        if (parts.any { it == "." || it == ".." }) throw TmpException("path traversal is not allowed")
        if (parts.isEmpty()) throw TmpException("empty path")
        return parts.joinToString("/")
    }

    private fun idFor(path: String): String =
        TmpCrypto.sha256Hex(path.toByteArray(StandardCharsets.UTF_8)).take(32)

    private fun writeHeader() {
        val buf = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(HEADER_MAGIC)
        buf.put(HEADER_VERSION.toByte())
        buf.putInt(iterations)
        buf.put(salt)
        writeAtomic(root.resolve(HEADER_FILE), buf.array())
    }

    private fun persistManifest() {
        val container = TmpContainer.write(serializeManifest(), key, chunkSize, 6)
        writeAtomic(root.resolve(MANIFEST_FILE), container)
    }

    private fun serializeManifest(): ByteArray {
        val sb = StringBuilder()
        sb.append(MANIFEST_MAGIC).append('\n')
        for (entry in entries.values.sortedBy { it.path }) {
            val history = entry.history.joinToString(",") { "${it.hash}@${it.timestamp}" }
            sb.append(URLEncoder.encode(entry.path, "UTF-8")).append('\t')
                .append(entry.partition.name).append('\t')
                .append(entry.modelId ?: "-").append('\t')
                .append(entry.pinned.name).append('\t')
                .append(entry.created).append('\t')
                .append(entry.updated).append('\t')
                .append(entry.size).append('\t')
                .append(if (entry.trashed) "1" else "0").append('\t')
                .append(history).append('\t')
                .append((entry.version - 1).coerceAtLeast(0)).append('\n')
        }
        return sb.toString().toByteArray(StandardCharsets.UTF_8)
    }

    private fun loadManifest() {
        entries.clear()
        val manifestPath = root.resolve(MANIFEST_FILE)
        if (!Files.exists(manifestPath)) return
        val plain = try {
            TmpContainer.readAll(Files.readAllBytes(manifestPath), key)
        } catch (e: Exception) {
            throw TmpWrongPassword()
        }
        val lines = String(plain, StandardCharsets.UTF_8).split('\n')
        when (lines.firstOrNull()) {
            MANIFEST_MAGIC -> parseV2(lines)
            LEGACY_MANIFEST_MAGIC -> migrateV1(lines)
            else -> throw TmpException("bad TMP manifest")
        }
    }

    private fun parseV2(lines: List<String>) {
        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            val fields = line.split('\t')
            if (fields.size != 10) throw TmpException("bad TMP manifest line")
            val history = fields[8].split(',').filter { it.isNotBlank() }.map {
                val parts = it.split('@')
                VersionRef(parts[0], parts.getOrElse(1) { "0" }.toLong())
            }
            if (history.isEmpty()) continue
            val current = fields[9].toInt().coerceIn(0, history.lastIndex)
            val entry = TmpEntry(
                path = URLDecoder.decode(fields[0], "UTF-8"),
                partition = TmpPartition.valueOf(fields[1]),
                modelId = if (fields[2] == "-") null else fields[2],
                pinned = PinMode.valueOf(fields[3]),
                created = fields[4].toLong(),
                updated = fields[5].toLong(),
                size = fields[6].toLong(),
                trashed = fields[7] == "1",
                history = history,
                version = current + 1,
                sha256 = history[current].hash,
            )
            entries[entry.path] = entry
        }
    }

    /** One-time conversion from the per-path layout to content-addressed blobs. */
    private fun migrateV1(lines: List<String>) {
        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            val fields = line.split('\t')
            if (fields.size != 10) throw TmpException("bad legacy manifest line")
            val path = URLDecoder.decode(fields[0], "UTF-8")
            val partition = TmpPartition.valueOf(fields[1])
            val modelId = if (fields[2] == "-") null else fields[2]
            val pinned = PinMode.valueOf(fields[3])
            val created = fields[4].toLong()
            val updated = fields[5].toLong()
            val version = fields[6].toInt()
            val size = fields[8].toLong()
            val trashed = fields[9] == "1"

            val dir = root.resolve("data").resolve(idFor(path))
            val history = ArrayList<VersionRef>()
            for (v in 1..version) {
                val file = dir.resolve("$v.tmpc")
                if (!Files.exists(file)) continue
                val plain = TmpContainer.readAllFromFile(file, key)
                val hash = TmpCrypto.sha256Hex(plain)
                ensureBlob(hash, plain, compressionLevels[partition] ?: 6)
                history.add(VersionRef(hash, Files.getLastModifiedTime(file).toMillis()))
            }
            if (history.isEmpty()) continue
            val entry = TmpEntry(
                path = path,
                partition = partition,
                modelId = modelId,
                version = history.size,
                size = size,
                sha256 = history.last().hash,
                pinned = pinned,
                created = created,
                updated = updated,
                trashed = trashed,
                history = history,
            )
            entries[entry.path] = entry
        }
        persistManifest()
    }

    private fun writeAtomic(target: Path, bytes: ByteArray) {
        val parent = target.parent
        Files.createDirectories(parent)
        val tmp = parent.resolve(target.fileName.toString() + ".new")
        FileChannel.open(
            tmp,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        ).use { channel ->
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
        }
        Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}
