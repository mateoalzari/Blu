package io.github.mateoalzari.blu.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Cifra datos con AES-256-GCM y una clave que vive en Android Keystore y no puede salir de ahí.
 *
 * Hace falta porque Keystore recién guarda claves Ed25519 desde Android 13, y Blu funciona desde
 * Android 8. Formato: IV (12 bytes) + datos cifrados + etiqueta (16 bytes).
 */
object KeystoreCipher {
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "blu.identity"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16

    fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // Keystore elige un IV al azar en cada cifrado.
        cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: newKey())
        check(cipher.iv.size == IV_BYTES)
        return cipher.iv + cipher.doFinal(plain)
    }

    /** Null si la clave de Keystore ya no existe o si los datos están dañados. */
    fun decrypt(data: ByteArray): ByteArray? {
        if (data.size < IV_BYTES + TAG_BYTES) return null
        val key = existingKey() ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, data, 0, IV_BYTES))
        return try {
            cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
        } catch (_: AEADBadTagException) {
            null
        }
    }

    private fun existingKey(): SecretKey? =
        KeyStore.getInstance(PROVIDER).apply { load(null) }.getKey(ALIAS, null) as SecretKey?

    private fun newKey(): SecretKey {
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val spec = KeyGenParameterSpec.Builder(ALIAS, purposes)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            .apply { init(spec) }
            .generateKey()
    }
}
