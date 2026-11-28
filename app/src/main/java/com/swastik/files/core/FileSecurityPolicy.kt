package com.swastik.files.core

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

data class LockoutStatus(
    val isLockedOut: Boolean,
    val remainingSeconds: Long,
    val lockedUntilMs: Long,
)

/**
 * Pure JVM security primitives: path-traversal / Zip-Slip validation, PBKDF2 PIN hashing,
 * brute-force backoff policy, and chunked AES-256-GCM streaming cipher.
 */
object FileSecurityPolicy {
    private const val PBKDF2_ITERATIONS = 100_000
    private const val PBKDF2_KEY_BITS = 256
    private const val AES_GCM_TAG_BITS = 128
    private const val CHUNK_MAGIC = 0x50465631 // "PFV1"
    private const val CHUNK_SIZE_BYTES = 64 * 1024
    private const val BASE_NONCE_BYTES = 12

    private val secureRandom = SecureRandom()

    fun isValidSingleFileName(name: String): Boolean {
        if (name.isBlank() || name == "." || name == "..") return false
        if (name.length > 255) return false
        return name.none { it == '/' || it == '\\' || it == '\u0000' }
    }

    /**
     * Resolves [relativePath] safely inside [baseDir], throwing SecurityException on Zip-Slip
     * or path-traversal escapes (`../`, absolute paths, NUL bytes).
     */
    fun resolveSafeChildPath(baseDir: File, relativePath: String): File {
        if (relativePath.isBlank() || relativePath.contains('\u0000')) {
            throw SecurityException("Invalid relative entry name")
        }
        val baseCanonical = baseDir.canonicalFile
        val target = File(baseCanonical, relativePath).canonicalFile
        val basePrefix = baseCanonical.path.let {
            if (it.endsWith(File.separator)) it else it + File.separator
        }
        if (target.path != baseCanonical.path && !target.path.startsWith(basePrefix)) {
            throw SecurityException("Blocked path traversal attempt: $relativePath")
        }
        return target
    }

    fun generateSaltHex(): String {
        val salt = ByteArray(16)
        secureRandom.nextBytes(salt)
        return bytesToHex(salt)
    }

    fun hashPin(pin: CharArray, saltHex: String): String {
        val salt = hexToBytes(saltHex)
        val spec = PBEKeySpec(pin, salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS)
        val algorithms = listOf("PBKDF2WithHmacSHA256", "PBKDF2WithHmacSHA1")
        var lastError: Exception? = null
        for (alg in algorithms) {
            try {
                val factory = SecretKeyFactory.getInstance(alg)
                val derived = factory.generateSecret(spec).encoded
                val encoded = bytesToHex(derived)
                val tag = if (alg.endsWith("SHA256")) "sha256" else "sha1"
                return "$tag:$encoded"
            } catch (ex: Exception) {
                lastError = ex
            }
        }
        throw IllegalStateException("PBKDF2 unavailable", lastError)
    }

    fun verifyPin(pin: CharArray, saltHex: String, storedHash: String): Boolean {
        if (saltHex.isBlank() || storedHash.isBlank()) return false
        val colon = storedHash.indexOf(':')
        val algTag = if (colon > 0) storedHash.substring(0, colon) else "sha256"
        val expectedHex = if (colon > 0) storedHash.substring(colon + 1) else storedHash
        val expectedBytes = hexToBytes(expectedHex)
        val salt = hexToBytes(saltHex)
        val alg = if (algTag == "sha1") "PBKDF2WithHmacSHA1" else "PBKDF2WithHmacSHA256"
        val spec = PBEKeySpec(pin, salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS)
        val actualBytes = SecretKeyFactory.getInstance(alg).generateSecret(spec).encoded
        return MessageDigest.isEqual(expectedBytes, actualBytes)
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Invalid hex length" }
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex character" }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun evaluateAttemptLockout(
        failedAttempts: Int,
        nowMs: Long,
        currentLockedUntilMs: Long,
    ): LockoutStatus {
        if (nowMs < currentLockedUntilMs) {
            val remSec = ((currentLockedUntilMs - nowMs + 999L) / 1000L).coerceAtLeast(1L)
            return LockoutStatus(true, remSec, currentLockedUntilMs)
        }
        if (failedAttempts < 5) {
            return LockoutStatus(false, 0L, 0L)
        }
        val exponent = (failedAttempts - 5).coerceAtMost(4)
        val penaltyMs = 30_000L shl exponent // 30s, 60s, 120s, 240s, 480s
        val until = nowMs + penaltyMs
        return LockoutStatus(true, penaltyMs / 1000L, until)
    }

    /**
     * Encrypts [input] into [output] in 64 KB authenticated AES-256-GCM chunks with unique per-chunk nonces
     * and AAD binding chunk index + EOF bit, keeping RAM constant even for multi-GB videos.
     */
    fun encryptStreamChunked(input: InputStream, output: OutputStream, key: SecretKey) {
        val baseNonce = ByteArray(BASE_NONCE_BYTES)
        secureRandom.nextBytes(baseNonce)

        val header = ByteBuffer.allocate(4 + BASE_NONCE_BYTES)
        header.putInt(CHUNK_MAGIC)
        header.put(baseNonce)
        output.write(header.array())

        val buffer = ByteArray(CHUNK_SIZE_BYTES)
        var chunkIndex = 0L

        while (true) {
            val read = readFullyChunk(input, buffer)
            if (read == 0 && chunkIndex > 0L) break

            val isFinal = read < buffer.size
            val chunkNonce = deriveChunkNonce(baseNonce, chunkIndex)
            val aad = buildChunkAad(chunkIndex, isFinal)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(AES_GCM_TAG_BITS, chunkNonce))
            cipher.updateAAD(aad)
            val encrypted = cipher.doFinal(buffer, 0, read)

            val chunkHeader = ByteBuffer.allocate(5)
            chunkHeader.putInt(encrypted.size)
            chunkHeader.put(if (isFinal) 1.toByte() else 0.toByte())
            output.write(chunkHeader.array())
            output.write(encrypted)

            chunkIndex++
            if (isFinal) break
        }
        output.flush()
    }

    fun decryptStreamChunked(input: InputStream, output: OutputStream, key: SecretKey) {
        val headerBytes = ByteArray(4 + BASE_NONCE_BYTES)
        if (!readExact(input, headerBytes)) {
            throw SecurityException("Corrupted or truncated vault file header")
        }
        val header = ByteBuffer.wrap(headerBytes)
        val magic = header.int
        if (magic != CHUNK_MAGIC) {
            throw SecurityException("Unsupported vault format")
        }
        val baseNonce = ByteArray(BASE_NONCE_BYTES)
        header.get(baseNonce)

        val chunkHeaderBytes = ByteArray(5)
        var chunkIndex = 0L
        var seenFinal = false

        while (true) {
            val firstByte = input.read()
            if (firstByte == -1) break
            chunkHeaderBytes[0] = firstByte.toByte()
            if (!readExact(input, chunkHeaderBytes, 1, 4)) {
                throw SecurityException("Truncated vault chunk header")
            }

            val meta = ByteBuffer.wrap(chunkHeaderBytes)
            val cipherLen = meta.int
            val isFinal = meta.get().toInt() == 1
            if (cipherLen <= 0 || cipherLen > CHUNK_SIZE_BYTES + 64) {
                throw SecurityException("Invalid encrypted chunk size")
            }

            val cipherBytes = ByteArray(cipherLen)
            if (!readExact(input, cipherBytes)) {
                throw SecurityException("Truncated encrypted chunk payload")
            }

            val chunkNonce = deriveChunkNonce(baseNonce, chunkIndex)
            val aad = buildChunkAad(chunkIndex, isFinal)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(AES_GCM_TAG_BITS, chunkNonce))
            cipher.updateAAD(aad)
            val plain = cipher.doFinal(cipherBytes)
            output.write(plain)

            chunkIndex++
            if (isFinal) {
                seenFinal = true
                break
            }
        }
        if (!seenFinal) {
            throw SecurityException("Encrypted stream terminated without final chunk")
        }
        output.flush()
    }

    private fun deriveChunkNonce(baseNonce: ByteArray, index: Long): ByteArray {
        val nonce = baseNonce.copyOf()
        val idxBytes = ByteBuffer.allocate(8).putLong(index).array()
        for (i in 0 until 8) {
            nonce[4 + i] = (nonce[4 + i].toInt() xor idxBytes[i].toInt()).toByte()
        }
        return nonce
    }

    private fun buildChunkAad(index: Long, isFinal: Boolean): ByteArray {
        return ByteBuffer.allocate(9)
            .putLong(index)
            .put(if (isFinal) 1.toByte() else 0.toByte())
            .array()
    }

    private fun readFullyChunk(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val n = input.read(buffer, total, buffer.size - total)
            if (n == -1) break
            total += n
        }
        return total
    }

    private fun readExact(input: InputStream, target: ByteArray, offset: Int = 0, len: Int = target.size): Boolean {
        var pos = 0
        while (pos < len) {
            val n = input.read(target, offset + pos, len - pos)
            if (n == -1) return false
            pos += n
        }
        return true
    }
}
