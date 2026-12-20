package com.dark.tool_neuron.tmp

import com.dark.hxs_encryptor.HxsEncryptor
import java.nio.CharBuffer

/**
 * D2: production key derivation through the app's Argon2id (BoringSSL-backed).
 *
 * PBKDF2 remains the JVM-test fallback. Argon2id is memory-hard, so a stolen
 * database cannot be attacked cheaply on GPUs/ASICs.
 *
 * The `iterations` argument of [TmpKeyDeriver] is a PBKDF2 concept and is
 * ignored here; Argon2 uses [timeCost] instead.
 */
class Argon2idDeriver(
    private val memoryKiB: Int = 65_536,
    private val timeCost: Int = 3,
    private val parallelism: Int = 4,
) : TmpKeyDeriver {

    private val encryptor = HxsEncryptor()

    override fun derive(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val bytes = utf8(password)
        return try {
            encryptor.argon2id(
                password = bytes,
                salt = salt,
                tCost = timeCost,
                mCost = memoryKiB,
                parallelism = parallelism,
                hashLen = 32,
            )
        } finally {
            bytes.fill(0)
        }
    }

    private fun utf8(chars: CharArray): ByteArray {
        val buffer = Charsets.UTF_8.encode(CharBuffer.wrap(chars))
        val out = ByteArray(buffer.remaining())
        buffer.get(out)
        if (buffer.hasArray()) buffer.array().fill(0)
        return out
    }
}
