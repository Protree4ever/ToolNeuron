package com.dark.tool_neuron.tmp

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Key derivation is pluggable so the Android build can use the HXS Argon2id
 * deriver while JVM tests use PBKDF2.
 */
fun interface TmpKeyDeriver {
    fun derive(password: CharArray, salt: ByteArray, iterations: Int): ByteArray
}

object Pbkdf2Deriver : TmpKeyDeriver {
    override fun derive(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return factory.generateSecret(PBEKeySpec(password, salt, iterations, 256)).encoded
    }
}

object TmpCrypto {
    const val SALT_BYTES = 16
    const val NONCE_BYTES = 12
    const val TAG_BITS = 128
    const val DEFAULT_ITERATIONS = 210_000

    private val rng = SecureRandom()

    fun newSalt(): ByteArray = ByteArray(SALT_BYTES).also(rng::nextBytes)

    fun newNonce(): ByteArray = ByteArray(NONCE_BYTES).also(rng::nextBytes)

    fun deriveKey(
        password: CharArray,
        salt: ByteArray,
        iterations: Int = DEFAULT_ITERATIONS,
        deriver: TmpKeyDeriver = Pbkdf2Deriver,
    ): SecretKey = SecretKeySpec(deriver.derive(password, salt, iterations), "AES")

    fun encrypt(key: SecretKey, nonce: ByteArray, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        return cipher.doFinal(plaintext)
    }

    fun decrypt(key: SecretKey, nonce: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        return cipher.doFinal(ciphertext)
    }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun sha256Hex(data: ByteArray): String =
        sha256(data).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
