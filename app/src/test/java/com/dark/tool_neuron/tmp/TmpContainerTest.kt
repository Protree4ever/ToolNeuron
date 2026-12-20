package com.dark.tool_neuron.tmp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import javax.crypto.SecretKey

class TmpContainerTest {
    private fun key(password: String = "pw"): SecretKey =
        TmpCrypto.deriveKey(password.toCharArray(), ByteArray(16) { 7 }, 1000)

    @Test
    fun roundTripPlain() {
        val data = "hello world ".repeat(1000).toByteArray()
        val container = TmpContainer.write(data, null, chunkSize = 1024)
        assertArrayEquals(data, TmpContainer.readAll(container, null))
        assertEquals(data.size.toLong(), TmpContainer.size(container, null))
    }

    @Test
    fun roundTripEncrypted() {
        val k = key()
        val data = ByteArray(200_000) { (it % 251).toByte() }
        val container = TmpContainer.write(data, k, chunkSize = 4096)
        assertArrayEquals(data, TmpContainer.readAll(container, k))
        assertTrue(TmpContainer.isEncrypted(container))
    }

    @Test
    fun rangeAcrossChunks() {
        val data = ByteArray(10_000) { it.toByte() }
        val container = TmpContainer.write(data, null, chunkSize = 1000)
        val slice = TmpContainer.readRange(container, 950L, 1200, null)
        assertArrayEquals(data.copyOfRange(950, 950 + 1200), slice)
    }

    @Test
    fun compressesRepetitiveText() {
        val data = "abcdefgh ".repeat(20_000).toByteArray()
        val container = TmpContainer.write(data, null, chunkSize = 8192)
        assertTrue(
            "expected compression, got ${container.size} vs ${data.size}",
            container.size < data.size / 2,
        )
    }

    @Test
    fun tamperDetected() {
        val data = "sensitive".repeat(100).toByteArray()
        val container = TmpContainer.write(data, null, chunkSize = 256)
        container[container.size - 1] = (container[container.size - 1].toInt() xor 0xFF).toByte()
        try {
            TmpContainer.readAll(container, null)
            fail("tampered container was accepted")
        } catch (expected: Exception) {
            // checksum failure is the point
        }
    }

    @Test
    fun wrongKeyRejected() {
        val container = TmpContainer.write("secret".toByteArray(), key("pw"))
        try {
            TmpContainer.readAll(container, key("other"))
            fail("wrong key accepted")
        } catch (expected: Exception) {
            // authentication failure is the point
        }
    }
}
