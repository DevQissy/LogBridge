package com.logbridge.adb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyStore
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Creates the ADB host key exactly once and keeps it for the lifetime of the installation.
 *
 * The RSA key pair is generated in software (Android Keystore keys cannot be exported, and
 * ADB needs the raw private key to sign the challenge). The PKCS#8 encoding of the private
 * key is encrypted with an AES-256-GCM key that lives in the Android Keystore and never
 * leaves it. Both files sit in the app private directory.
 */
class AdbKeyManager(context: Context) {

    private val directory = File(context.filesDir, "adb_keys")
    private val privateKeyFile = File(directory, "adb_private_key.enc")
    private val publicKeyFile = File(directory, "adb_public_key.der")

    /**
     * Decrypted key, kept for the process lifetime.
     *
     * Reading it back means an AES-GCM decrypt through the Keystore, and the Wi-Fi path asks for
     * the key twice per connection (private key + certificate), so caching avoids pointless work.
     */
    @Volatile
    private var cached: KeyPair? = null

    /** Returns the persisted key pair, generating and storing a new one on first use. */
    @Synchronized
    fun getOrCreateKeyPair(): KeyPair {
        cached?.let { return it }
        val keyPair = loadKeyPair() ?: AdbCrypto.generate().keyPair.also { storeKeyPair(it) }
        cached = keyPair
        return keyPair
    }

    /** True when a key is already stored, used to tell first time pairing apart in the UI. */
    fun hasKeyPair(): Boolean = privateKeyFile.exists() && publicKeyFile.exists()

    private fun loadKeyPair(): KeyPair? {
        if (!privateKeyFile.exists() || !publicKeyFile.exists()) return null
        return try {
            val privateBytes = decrypt(privateKeyFile.readBytes())
            val publicBytes = publicKeyFile.readBytes()
            val factory = KeyFactory.getInstance("RSA")
            KeyPair(
                factory.generatePublic(X509EncodedKeySpec(publicBytes)),
                factory.generatePrivate(PKCS8EncodedKeySpec(privateBytes)),
            )
        } catch (e: Exception) {
            // Key material from a previous installation or a wiped Keystore: start over.
            Log.w(TAG, "Stored ADB key cannot be read, generating a new one", e)
            privateKeyFile.delete()
            publicKeyFile.delete()
            null
        }
    }

    private fun storeKeyPair(keyPair: KeyPair) {
        directory.mkdirs()
        writeAtomically(publicKeyFile, keyPair.public.encoded)
        writeAtomically(privateKeyFile, encrypt(keyPair.private.encoded))
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(target)) {
            target.writeBytes(bytes)
            temp.delete()
        }
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val cipherText = cipher.doFinal(plain)
        val iv = cipher.iv
        return ByteArray(1 + iv.size + cipherText.size).also { out ->
            out[0] = FORMAT_VERSION
            System.arraycopy(iv, 0, out, 1, iv.size)
            System.arraycopy(cipherText, 0, out, 1 + iv.size, cipherText.size)
        }
    }

    private fun decrypt(stored: ByteArray): ByteArray {
        require(stored.size > 1 + IV_LENGTH) { "Corrupted key file" }
        require(stored[0] == FORMAT_VERSION) { "Unsupported key file version" }
        val iv = stored.copyOfRange(1, 1 + IV_LENGTH)
        val cipherText = stored.copyOfRange(1 + IV_LENGTH, stored.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_LENGTH_BITS, iv))
        return cipher.doFinal(cipherText)
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val TAG = "AdbKeyManager"
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "logbridge_adb_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        const val TAG_LENGTH_BITS = 128
        const val FORMAT_VERSION: Byte = 1
    }
}
