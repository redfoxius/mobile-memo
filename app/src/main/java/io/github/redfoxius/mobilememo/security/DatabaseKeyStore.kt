package io.github.redfoxius.mobilememo.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.redfoxius.mobilememo.data.MemoDatabase
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the database passphrase.
 *
 * The passphrase is 32 random bytes, stored on disk only in encrypted form. It is
 * encrypted with an AES-GCM key that lives in the Android Keystore (hardware-backed
 * where available) and can only be used for [AUTH_VALIDITY_SECONDS] after the user
 * passes a biometric or screen-lock check. Without that check the passphrase, and so
 * the database, cannot be read.
 */
class DatabaseKeyStore(private val context: Context) {

    private val wrappedFile get() = File(context.noBackupFilesDir, WRAPPED_FILE)

    /**
     * Returns the passphrase, creating a new one on first run.
     * Must be called right after a successful authentication.
     *
     * @throws android.security.keystore.KeyPermanentlyInvalidatedException when the
     *   screen lock was removed and the key is gone for good.
     * @throws android.security.keystore.UserNotAuthenticatedException when the
     *   authentication was not accepted by the Keystore.
     */
    fun loadOrCreatePassphrase(): ByteArray {
        val existingKey = keyStore().getKey(KEY_ALIAS, null) as SecretKey?
        val file = wrappedFile
        if (existingKey != null && file.exists()) {
            return decrypt(existingKey, file.readBytes())
        }
        // Either the first run, or the key/passphrase pair is incomplete. An old
        // database cannot be opened without both, so start clean.
        context.deleteDatabase(MemoDatabase.NAME)
        val key = existingKey ?: generateKey()
        val passphrase = ByteArray(PASSPHRASE_BYTES).also { SecureRandom().nextBytes(it) }
        file.writeBytes(encrypt(key, passphrase))
        return passphrase
    }

    /** Deletes the key, the wrapped passphrase and the database. All data is lost. */
    fun wipe() {
        runCatching { keyStore().deleteEntry(KEY_ALIAS) }
        wrappedFile.delete()
        context.deleteDatabase(MemoDatabase.NAME)
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun generateKey(): SecretKey {
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            // Adding a new fingerprint should not destroy the user's notes.
            .setInvalidatedByBiometricEnrollment(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(
                AUTH_VALIDITY_SECONDS,
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(AUTH_VALIDITY_SECONDS)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply { init(builder.build()) }
            .generateKey()
    }

    // File layout: [iv length: 1 byte][iv][ciphertext + GCM tag]
    private fun encrypt(key: SecretKey, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
        val iv = cipher.iv
        return byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(plain)
    }

    private fun decrypt(key: SecretKey, data: ByteArray): ByteArray {
        val ivLength = data[0].toInt()
        val iv = data.copyOfRange(1, 1 + ivLength)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        }
        return cipher.doFinal(data, 1 + ivLength, data.size - 1 - ivLength)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "mobile_memo_db_key"
        const val WRAPPED_FILE = "db_key.bin"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val PASSPHRASE_BYTES = 32
        const val AUTH_VALIDITY_SECONDS = 30
    }
}
