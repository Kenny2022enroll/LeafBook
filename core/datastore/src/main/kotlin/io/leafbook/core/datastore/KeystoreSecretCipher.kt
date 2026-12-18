package io.leafbook.core.datastore

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Raised when a secret cannot be protected; the caller should tell the user instead of storing it openly. */
class SecretStorageException(message: String, cause: Throwable) : Exception(message, cause)

/**
 * [SecretCipher] backed by the Android Keystore.
 *
 * The AES key is generated inside the keystore and is used there without ever being exported, so
 * the stored text is worthless without this device – and so are the secrets after a backup has
 * been restored onto another phone, which is why [decrypt] reports failure rather than guessing.
 *
 * The stored form is Base64 of `version (1) | IV length (1) | IV | AES-GCM ciphertext + tag`.
 * The IV is fresh for every encryption and a fresh key is made the first time it is needed, or
 * again if the old one was invalidated.
 */
class KeystoreSecretCipher(private val alias: String = DEFAULT_ALIAS) : SecretCipher {
    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    private var cachedKey: SecretKey? = null

    override fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val iv = cipher.iv
            val container = ByteBuffer.allocate(2 + iv.size + sealed.size)
                .put(VERSION)
                .put(iv.size.toByte())
                .put(iv)
                .put(sealed)
            Base64.getEncoder().encodeToString(container.array())
        } catch (e: Exception) {
            throw SecretStorageException("The secret could not be protected on this device", e)
        }
    }

    override fun decrypt(encoded: String): String? {
        if (encoded.isEmpty()) return ""
        return try {
            val container = ByteBuffer.wrap(Base64.getDecoder().decode(encoded))
            if (container.get() != VERSION) return null
            val ivLength = container.get().toInt()
            if (ivLength < MIN_IV_BYTES || ivLength > MAX_IV_BYTES || ivLength > container.remaining()) return null
            val iv = ByteArray(ivLength).also(container::get)
            val sealed = ByteArray(container.remaining()).also(container::get)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(sealed), Charsets.UTF_8)
        } catch (e: Exception) {
            // Whatever went wrong, this ciphertext will not open again: forget the key so that the
            // next save starts over instead of failing the same way forever.
            cachedKey = null
            runCatching { keyStore.deleteEntry(alias) }
            null
        }
    }

    @Synchronized
    private fun key(): SecretKey {
        cachedKey?.let { return it }
        (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { key ->
            cachedKey = key
            return key
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey().also { cachedKey = it }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val DEFAULT_ALIAS = "leafbook.secrets"
        const val KEY_BITS = 256
        const val TAG_BITS = 128

        /** First byte of the stored form, so that a later format can be told apart. */
        const val VERSION: Byte = 1
        const val MIN_IV_BYTES = 12
        const val MAX_IV_BYTES = 16
    }
}
