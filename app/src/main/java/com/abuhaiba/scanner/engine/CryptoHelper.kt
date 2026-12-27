package com.abuhaiba.scanner.engine

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional client-side AES-256-GCM encryption before uploading backups to Google Drive.
 */
object CryptoHelper {
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val ITERATIONS = 10000
    private const val KEY_BITS = 256

    fun encrypt(data: ByteArray, passphrase: String): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { random.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { random.nextBytes(it) }
        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(data)
        return salt + iv + encrypted
    }

    fun decrypt(payload: ByteArray, passphrase: String): ByteArray {
        require(payload.size > SALT_LEN + IV_LEN) { "Invalid encrypted payload" }
        val salt = payload.copyOfRange(0, SALT_LEN)
        val iv = payload.copyOfRange(SALT_LEN, SALT_LEN + IV_LEN)
        val encrypted = payload.copyOfRange(SALT_LEN + IV_LEN, payload.size)
        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(encrypted)
    }

    fun encryptString(text: String, passphrase: String): String =
        Base64.encodeToString(encrypt(text.toByteArray(Charsets.UTF_8), passphrase), Base64.NO_WRAP)

    fun decryptString(encoded: String, passphrase: String): String =
        String(decrypt(Base64.decode(encoded, Base64.NO_WRAP), passphrase), Charsets.UTF_8)

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }
}
