package com.swastik.files.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.crypto.KeyGenerator

class FileSecurityPolicyTest {
    @Test
    fun fileNameValidationRejectsTraversalAndIllegalChars() {
        assertTrue(FileSecurityPolicy.isValidSingleFileName("report_2026.pdf"))
        assertFalse(FileSecurityPolicy.isValidSingleFileName(""))
        assertFalse(FileSecurityPolicy.isValidSingleFileName("."))
        assertFalse(FileSecurityPolicy.isValidSingleFileName(".."))
        assertFalse(FileSecurityPolicy.isValidSingleFileName("dir/file.txt"))
        assertFalse(FileSecurityPolicy.isValidSingleFileName("dir\\file.txt"))
        assertFalse(FileSecurityPolicy.isValidSingleFileName("bad\u0000name"))
        assertFalse(FileSecurityPolicy.isValidSingleFileName("a".repeat(256)))
    }

    @Test
    fun resolveSafeChildPathBlocksZipSlipAndAllowsSafeSubpaths() {
        val base = Files.createTempDirectory("safe_base").toFile()
        try {
            val ok = FileSecurityPolicy.resolveSafeChildPath(base, "docs/sub/notes.txt")
            assertTrue(ok.canonicalPath.startsWith(base.canonicalPath + File.separator))

            assertThrows(SecurityException::class.java) {
                FileSecurityPolicy.resolveSafeChildPath(base, "../../etc/passwd")
            }
            assertThrows(SecurityException::class.java) {
                FileSecurityPolicy.resolveSafeChildPath(base, "nested/../../escape.txt")
            }
            assertThrows(SecurityException::class.java) {
                FileSecurityPolicy.resolveSafeChildPath(base, "bad\u0000.txt")
            }
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun pbkdf2PinHashVerifiesCorrectPinAndRejectsWrongPin() {
        val salt = FileSecurityPolicy.generateSaltHex()
        val hash = FileSecurityPolicy.hashPin("2580".toCharArray(), salt)

        assertTrue(FileSecurityPolicy.verifyPin("2580".toCharArray(), salt, hash))
        assertFalse(FileSecurityPolicy.verifyPin("2581".toCharArray(), salt, hash))
        assertFalse(FileSecurityPolicy.verifyPin("".toCharArray(), salt, hash))
    }

    @Test
    fun attemptLockoutAppliesExponentialBackoffAfterFiveFailures() {
        val unlocked = FileSecurityPolicy.evaluateAttemptLockout(4, nowMs = 1_000L, currentLockedUntilMs = 0L)
        assertFalse(unlocked.isLockedOut)

        val fifthFail = FileSecurityPolicy.evaluateAttemptLockout(5, nowMs = 1_000L, currentLockedUntilMs = 0L)
        assertTrue(fifthFail.isLockedOut)
        assertEquals(30L, fifthFail.remainingSeconds)
        assertEquals(31_000L, fifthFail.lockedUntilMs)

        val sixthFail = FileSecurityPolicy.evaluateAttemptLockout(6, nowMs = 40_000L, currentLockedUntilMs = 0L)
        assertTrue(sixthFail.isLockedOut)
        assertEquals(60L, sixthFail.remainingSeconds)
    }

    @Test
    fun chunkedAesGcmEncryptDecryptRoundTripsEmptyAndMultiChunkPayloads() {
        val keyGen = KeyGenerator.getInstance("AES")
        keyGen.init(256)
        val key = keyGen.generateKey()

        // 1. Empty payload
        val emptyEnc = ByteArrayOutputStream()
        FileSecurityPolicy.encryptStreamChunked(ByteArrayInputStream(ByteArray(0)), emptyEnc, key)
        val emptyDec = ByteArrayOutputStream()
        FileSecurityPolicy.decryptStreamChunked(ByteArrayInputStream(emptyEnc.toByteArray()), emptyDec, key)
        assertEquals(0, emptyDec.size())

        // 2. Multi-chunk payload (~160 KB spans 3 chunks)
        val payload = ByteArray(160 * 1024 + 17) { (it % 251).toByte() }
        val encOut = ByteArrayOutputStream()
        FileSecurityPolicy.encryptStreamChunked(ByteArrayInputStream(payload), encOut, key)
        val cipherBytes = encOut.toByteArray()

        val decOut = ByteArrayOutputStream()
        FileSecurityPolicy.decryptStreamChunked(ByteArrayInputStream(cipherBytes), decOut, key)
        assertArrayEquals(payload, decOut.toByteArray())

        // 3. Tamper detection
        val tampered = cipherBytes.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xFF).toByte()
        assertThrows(Exception::class.java) {
            FileSecurityPolicy.decryptStreamChunked(ByteArrayInputStream(tampered), ByteArrayOutputStream(), key)
        }

        // 4. Truncation detection
        val truncated = cipherBytes.copyOf(cipherBytes.size / 2)
        assertThrows(SecurityException::class.java) {
            FileSecurityPolicy.decryptStreamChunked(ByteArrayInputStream(truncated), ByteArrayOutputStream(), key)
        }
    }
}
