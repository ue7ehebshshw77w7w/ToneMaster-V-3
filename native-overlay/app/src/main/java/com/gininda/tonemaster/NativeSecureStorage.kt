package com.gininda.tonemaster

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-256-GCM sample encryption backed by a non-exportable Android Keystore key. */
object NativeSecureStorage {
    private const val ALIAS = "gininda.tonemaster.samples.v1"
    private val MAGIC = byteArrayOf(0x54, 0x4d, 0x53, 0x31)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return generator.generateKey()
    }

    fun encryptFile(source: File, destination: File): Boolean = try {
        destination.parentFile?.mkdirs()
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(), GCMParameterSpec(128, iv))
        FileOutputStream(destination).use { raw ->
            BufferedOutputStream(raw).use { out ->
                out.write(MAGIC)
                out.write(iv)
                CipherOutputStream(out, cipher).use { encrypted ->
                    FileInputStream(source).use { input -> input.copyTo(encrypted, 64 * 1024) }
                }
            }
        }
        true
    } catch (_: Exception) {
        destination.delete()
        false
    }

    fun decryptToFile(source: File, destination: File): Boolean = try {
        destination.parentFile?.mkdirs()
        FileInputStream(source).use { raw ->
            val header = ByteArray(16)
            var offset = 0
            while (offset < header.size) {
                val count = raw.read(header, offset, header.size - offset)
                if (count < 0) throw IllegalArgumentException("Encrypted sample header is incomplete")
                offset += count
            }
            if (!header.copyOfRange(0, 4).contentEquals(MAGIC)) throw IllegalArgumentException("Encrypted sample format is invalid")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, header.copyOfRange(4, 16)))
            CipherInputStream(BufferedInputStream(raw), cipher).use { decrypted ->
                FileOutputStream(destination).use { out -> decrypted.copyTo(out, 64 * 1024) }
            }
        }
        true
    } catch (_: Exception) {
        destination.delete()
        false
    }

    fun temporaryPlaintext(context: Context, source: File): File =
        File(File(context.cacheDir, "tm_sample_cache"), source.nameWithoutExtension + "_" + System.nanoTime() + ".wav")
}
