package dev.schrammel.personal_running_tracker.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Protects the random SQLCipher passphrase with a non-exportable Android Keystore key. */
internal object DatabaseKeyManager {
    private const val KEY_ALIAS = "personal_running_tracker_database_wrap_v1"
    private const val PREFS_NAME = "database_key_material"
    private const val PREF_ENVELOPE = "wrapped_passphrase_v1"
    private const val ENVELOPE_VERSION = "v1"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12

    @Synchronized
    fun getPassphrase(context: Context): ByteArray {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val envelope = prefs.getString(PREF_ENVELOPE, null)
        if (envelope != null) return decrypt(envelope).toByteArray(StandardCharsets.UTF_8)

        val randomPassphrase = ByteArray(32).also(SecureRandom()::nextBytes)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(randomPassphrase)
        persistPassphrase(context, encoded)
        randomPassphrase.fill(0)
        return encoded.toByteArray(StandardCharsets.UTF_8)
    }

    /** Installs key material recovered from a password-protected backup. */
    @Synchronized
    fun installPassphrase(context: Context, passphrase: ByteArray) {
        require(passphrase.isNotEmpty()) { "Database key is empty" }
        val value = String(passphrase, StandardCharsets.UTF_8)
        persistPassphrase(context, value)
    }

    private fun persistPassphrase(context: Context, passphrase: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = encrypt(passphrase)
        check(prefs.edit().putString(PREF_ENVELOPE, stored).commit()) {
            "Could not persist the database key envelope"
        }
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val encrypted = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        return listOf(
            ENVELOPE_VERSION,
            Base64.getEncoder().encodeToString(cipher.iv),
            Base64.getEncoder().encodeToString(encrypted),
        ).joinToString(".")
    }

    private fun decrypt(envelope: String): String {
        val parts = envelope.split('.')
        require(parts.size == 3 && parts[0] == ENVELOPE_VERSION) {
            "Unsupported database key envelope"
        }
        val iv = Base64.getDecoder().decode(parts[1])
        require(iv.size == GCM_IV_BYTES) { "Invalid database key envelope" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(Base64.getDecoder().decode(parts[2])), StandardCharsets.UTF_8)
    }

    private fun wrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }
}
