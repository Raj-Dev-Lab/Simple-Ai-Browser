package com.simpleaibrowser.sab.core.dashboard

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encryption seam for the vault (passwords + TOTP secrets).
 *
 * Production implementation [AndroidKeyStoreVaultCipher]: AES-256-GCM with a non-exportable
 * key held in AndroidKeyStore (generated on first use, never leaves secure hardware when the
 * device supports it). Output layout: [1-byte version][12-byte IV][ciphertext+tag].
 *
 * Tests inject a local-key [VaultCipher] because Robolectric has no AndroidKeyStore — the seam
 * is exactly one interface, and production code paths only ever see ciphertext.
 */
interface VaultCipher {
    fun encrypt(plainText: ByteArray): ByteArray
    fun decrypt(payload: ByteArray): ByteArray
}

class AndroidKeyStoreVaultCipher private constructor(private val keyAlias: String) : VaultCipher {

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val GCM_IV_BYTES = 12
        private const val PAYLOAD_VERSION = 1.toByte()

        /** Standard dashboard vault key. One key protects all vault rows. */
        const val DEFAULT_ALIAS = "sab_vault_master"

        fun getInstance(keyAlias: String = DEFAULT_ALIAS): AndroidKeyStoreVaultCipher =
            AndroidKeyStoreVaultCipher(keyAlias)
    }

    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun getOrCreateKey(): SecretKey {
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    override fun encrypt(plainText: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        require(iv.size == GCM_IV_BYTES) { "Unexpected GCM IV length ${iv.size}" }
        val encrypted = cipher.doFinal(plainText)
        return byteArrayOf(PAYLOAD_VERSION) + iv + encrypted
    }

    override fun decrypt(payload: ByteArray): ByteArray {
        require(payload.size > 1 + GCM_IV_BYTES) { "Vault payload too short" }
        require(payload[0] == PAYLOAD_VERSION) { "Unknown vault payload version ${payload[0]}" }
        val iv = payload.copyOfRange(1, 1 + GCM_IV_BYTES)
        val encrypted = payload.copyOfRange(1 + GCM_IV_BYTES, payload.size)
        val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(encrypted)
    }
}

/** Context-free helper so call sites never handle raw secret bytes longer than necessary. */
fun VaultCipher.encryptString(text: String): ByteArray = encrypt(text.toByteArray(Charsets.UTF_8))

fun VaultCipher.decryptString(payload: ByteArray): String =
    String(decrypt(payload), Charsets.UTF_8)

/** Guard used by dashboard code: erase a char array in place after use. */
fun CharArray.wipe() {
    for (i in indices) this[i] = ' '
}
