package dev.schrammel.personal_running_tracker.data

import android.content.Context
import android.util.Log
import net.sqlcipher.database.SQLiteDatabase

class EncryptionKeyManager {

    @Volatile
    private var INSTANCE: EncryptionKeyManager? = null

    fun getInstance(context: Context): EncryptionKeyManager {
        return INSTANCE ?: synchronized(this) {
            INSTANCE ?: create(context).also { INSTANCE = it }
        }
    }

    private fun create(context: Context): EncryptionKeyManager {
        return EncryptionKeyManager()
    }

    /**
     * Passphrase derived from constant salt.
     * Production should migrate this to Android Keystore.
     */
    fun getPassphrase(): ByteArray {
        return "personal_running_tracker_salt_2026".toByteArray()
    }
}
