package com.swastik.files.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.swastik.files.core.FileSecurityPolicy
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Envelope encryption using an AndroidKeyStore hardware-backed KEK (AES-256-GCM) that seals a
 * random 256-bit data encryption key (DEK) for fast streaming chunked encryption of vault files.
 */
class KeystoreCipher(context: Context) {
    private val appContext = context.applicationContext
    private val vaultDir = File(appContext.filesDir, "vault").apply { mkdirs() }
    private val sealedDekFile = File(vaultDir, "master_key.sealed")

    @Volatile
    private var cachedDek: SecretKey? = null

    fun clearSessionKey() {
        cachedDek = null
    }

    /**
     * Encrypts small metadata payloads (manifest JSON, hashed credentials) directly with the
     * AndroidKeyStore KEK using a Keystore-generated random IV.
     */
    fun sealMetadata(plainBytes: ByteArray): ByteArray {
        val kek = getOrCreateKek()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, kek)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plainBytes)
        return ByteBuffer.allocate(4 + iv.size + ciphertext.size)
            .putInt(iv.size)
            .put(iv)
            .put(ciphertext)
            .array()
    }

    fun unsealMetadata(sealedBlob: ByteArray): ByteArray {
        val buffer = ByteBuffer.wrap(sealedBlob)
        val ivLen = buffer.int
        if (ivLen !in 12..16 || ivLen > buffer.remaining()) {
            throw SecurityException("Corrupted metadata IV")
        }
        val iv = ByteArray(ivLen)
        buffer.get(iv)
        val ciphertext = ByteArray(buffer.remaining())
        buffer.get(ciphertext)

        val kek = getOrCreateKek()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    fun encryptFile(sourceFile: File, destFile: File) {
        val dek = getOrCreateDek()
        FileInputStream(sourceFile).buffered().use { input ->
            FileOutputStream(destFile).buffered().use { output ->
                FileSecurityPolicy.encryptStreamChunked(input, output, dek)
            }
        }
    }

    fun decryptFile(sourceFile: File, destFile: File) {
        val dek = getOrCreateDek()
        FileInputStream(sourceFile).buffered().use { input ->
            FileOutputStream(destFile).buffered().use { output ->
                FileSecurityPolicy.decryptStreamChunked(input, output, dek)
            }
        }
    }

    @Synchronized
    private fun getOrCreateDek(): SecretKey {
        cachedDek?.let { return it }
        val dek = if (sealedDekFile.exists()) {
            val raw = unsealMetadata(sealedDekFile.readBytes())
            SecretKeySpec(raw, "AES")
        } else {
            val keyGen = KeyGenerator.getInstance("AES")
            keyGen.init(256)
            val generated = keyGen.generateKey()
            val sealed = sealMetadata(generated.encoded)
            val tmp = File(vaultDir, "master_key.sealed.tmp")
            tmp.writeBytes(sealed)
            if (!tmp.renameTo(sealedDekFile)) {
                tmp.copyTo(sealedDekFile, overwrite = true)
                tmp.delete()
            }
            generated
        }
        cachedDek = dek
        return dek
    }

    private fun getOrCreateKek(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "personal_files_kek_v1"
    }
}
