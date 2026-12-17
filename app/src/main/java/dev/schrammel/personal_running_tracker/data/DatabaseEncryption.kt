package dev.schrammel.personal_running_tracker.data

import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase as FrameworkSQLiteDatabase
import android.os.Build
import dev.schrammel.personal_running_tracker.BuildConfig
import net.zetetic.database.sqlcipher.SQLiteDatabase as CipherSQLiteDatabase
import java.io.File
import java.io.FileInputStream
import java.nio.charset.StandardCharsets

internal data class DatabaseEncryptionState(
    val passphrase: ByteArray?,
    val plaintextBackup: File?,
)

/** Initializes SQLCipher and safely encrypts a database created by older app versions. */
internal object DatabaseEncryption {
    private const val DATABASE_NAME = "personal_running_tracker.db"
    private const val PLAINTEXT_BACKUP_SUFFIX = ".plaintext-before-encryption"
    private const val TEMP_SUFFIX = ".cipher-migration"
    private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(StandardCharsets.US_ASCII)

    fun prepare(context: Context): DatabaseEncryptionState {
        // Robolectric has no SQLCipher native library. Unit tests use Room's in-memory SQLite.
        if (isRobolectricRuntime()) return DatabaseEncryptionState(null, null)

        // Refuse to initialize the encrypted database on a rooted or tampered release device.
        // A root shell can extract the SQLCipher passphrase from the app's private data.
        // Debug builds skip this so local assembleDebug installs remain usable.
        if (!BuildConfig.DEBUG && isDeviceRootedOrTampered(context)) {
            throw IllegalStateException(
                "Device appears to be rooted or tampered; encrypted database initialization aborted.",
            )
        }

        System.loadLibrary("sqlcipher")
        val passphrase = DatabaseKeyManager.getPassphrase(context)
        val legacyPassphrase = DatabaseKeyManager.getLegacyPassphrase(context)
        val database = context.getDatabasePath(DATABASE_NAME)
        val backup = File(database.parentFile, database.name + PLAINTEXT_BACKUP_SUFFIX)
        val temp = File(database.parentFile, database.name + TEMP_SUFFIX)
        if (!database.exists()) return DatabaseEncryptionState(passphrase, null)

        if (canOpen(database, passphrase)) {
            return DatabaseEncryptionState(passphrase, backup.takeIf { it.exists() })
        }

        val sourceKey = when {
            isPlaintext(database) -> {
                checkpointPlaintextDatabase(database)
                ByteArray(0)
            }
            canOpen(database, legacyPassphrase) -> legacyPassphrase
            else -> throw IllegalStateException(
                "The running history database could not be opened with a known key; it was left unchanged.",
            )
        }

        check(!backup.exists()) {
            "A previous database migration backup exists; preserve it before retrying encryption."
        }
        temp.delete()
        try {
            exportEncryptedCopy(database, temp, sourceKey, passphrase)
            check(canOpen(temp, passphrase)) { "The encrypted database copy could not be verified." }
            check(database.renameTo(backup)) { "Could not preserve the original database before encryption." }
            if (!temp.renameTo(database)) {
                backup.renameTo(database)
                error("Could not install the encrypted database copy.")
            }
            deleteSidecars(database)
            return DatabaseEncryptionState(passphrase, backup)
        } catch (error: Exception) {
            temp.delete()
            if (!database.exists() && backup.exists()) backup.renameTo(database)
            throw error
        } finally {
            sourceKey.fill(0)
        }
    }

    private fun exportEncryptedCopy(source: File, target: File, sourceKey: ByteArray, targetKey: ByteArray) {
        val sourceDb = CipherSQLiteDatabase.openDatabase(
            source.absolutePath,
            sourceKey,
            null,
            CipherSQLiteDatabase.OPEN_READWRITE,
            null,
            null,
        )
        try {
            val targetPath = sqlString(target.canonicalPath)
            val targetPassphrase = sqlString(String(targetKey, StandardCharsets.UTF_8))
            sourceDb.rawExecSQL("ATTACH DATABASE '$targetPath' AS encrypted KEY '$targetPassphrase'")
            sourceDb.rawExecSQL("SELECT sqlcipher_export('encrypted')")
            sourceDb.rawExecSQL("DETACH DATABASE encrypted")
        } finally {
            sourceDb.close()
        }
    }

    private fun canOpen(file: File, passphrase: ByteArray): Boolean = try {
        val db = CipherSQLiteDatabase.openDatabase(
            file.absolutePath,
            passphrase,
            null,
            CipherSQLiteDatabase.OPEN_READONLY,
            null,
            null,
        )
        try {
            db.rawQuery("SELECT count(*) FROM sqlite_master", emptyArray<String>()).use { it.moveToFirst() }
        } finally {
            db.close()
        }
        true
    } catch (_: Exception) {
        false
    }

    fun canOpenEncryptedDatabase(file: File, passphrase: ByteArray): Boolean =
        canOpen(file, passphrase)

    /** Encrypts a plaintext or prior shared-key database extracted from a legacy backup. */
    fun encryptRestoredDatabase(context: Context, database: File, targetKey: ByteArray) {
        if (canOpen(database, targetKey)) return
        val legacyPassphrase = DatabaseKeyManager.getLegacyPassphrase(context)
        val sourceKey = when {
            isPlaintext(database) -> {
                checkpointPlaintextDatabase(database)
                ByteArray(0)
            }
            canOpen(database, legacyPassphrase) -> legacyPassphrase
            else -> throw IllegalStateException("The backup database is not a supported SQLite database.")
        }
        val temp = File(database.parentFile, database.name + TEMP_SUFFIX)
        val original = File(database.parentFile, database.name + ".pre-encryption")
        check(!original.exists()) { "A prior staged database copy already exists." }
        temp.delete()
        try {
            exportEncryptedCopy(database, temp, sourceKey, targetKey)
            check(canOpen(temp, targetKey)) { "The restored encrypted database could not be verified." }
            check(database.renameTo(original)) { "Could not preserve the staged database during encryption." }
            if (!temp.renameTo(database)) {
                original.renameTo(database)
                error("Could not install the encrypted restored database.")
            }
            check(canOpen(database, targetKey)) { "The installed encrypted database could not be verified." }
            original.delete()
            deleteSidecars(database)
        } catch (error: Exception) {
            temp.delete()
            if (!database.exists() && original.exists()) original.renameTo(database)
            throw error
        } finally {
            sourceKey.fill(0)
        }
    }

    private fun isPlaintext(file: File): Boolean {
        val header = ByteArray(SQLITE_HEADER.size)
        FileInputStream(file).use { input ->
            if (input.read(header) != header.size) return false
        }
        return header.contentEquals(SQLITE_HEADER)
    }

    private fun checkpointPlaintextDatabase(file: File) {
        val db = FrameworkSQLiteDatabase.openDatabase(
            file.absolutePath,
            null,
            FrameworkSQLiteDatabase.OPEN_READWRITE,
        )
        try {
            db.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { }
        } finally {
            db.close()
        }
    }

    private fun deleteSidecars(file: File) {
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            File(file.parentFile, file.name + suffix).delete()
        }
    }

    private fun sqlString(value: String): String = value.replace("'", "''")

    private fun isRobolectricRuntime(): Boolean = try {
        Class.forName("org.robolectric.Robolectric")
        true
    } catch (_: ClassNotFoundException) {
        false
    }

    /** Detects rooted or tampered devices that could expose the SQLCipher passphrase. */
    private fun isDeviceRootedOrTampered(context: Context): Boolean {
        // Test-keys indicate a userdebug/eng build.
        if (Build.TAGS.contains("test-keys")) return true
        // Common su binary locations.
        val suPaths = listOf(
            "/system/bin/su", "/system/xbin/su", "/system/sbin/su",
            "/sbin/su", "/vendor/bin/su", "/vendor/xbin/su",
            "/data/local/xbin/su", "/data/local/bin/su",
            "/data/local/su", "/system/sd/xbin/su",
        )
        if (suPaths.any { File(it).exists() }) return true
        // Presence of root management apps. getPackageInfo throws NameNotFoundException
        // when an app is absent (or filtered by package visibility), so catch it.
        val rootPackages = listOf(
            "com.chainfire.root", "com.topjohnwu.magisk",
            "com.koushikdutta.superuser", "com.noshufou.android.su",
        )
        val pm = context.packageManager
        return rootPackages.any { pkg ->
            try {
                pm.getPackageInfo(pkg, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }
    }
}
