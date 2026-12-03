package dev.schrammel.personal_running_tracker.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Password protection, restore validation, and zip-slip protection. */
@RunWith(RobolectricTestRunner::class)
class BackupManagerTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val password = "correct horse battery staple"
    private val databaseKey = "test-only-database-passphrase-material".toByteArray()
    private var migratedLegacyDatabase = false
    private val testProtector = object : BackupArchiveProtector {
        override fun write(file: File, password: String, addEntries: (ZipOutputStream) -> Unit) {
            file.parentFile?.mkdirs()
            val zipFile = File(file.parent, file.name + ".test.zip")
            ZipOutputStream(FileOutputStream(zipFile)).use(addEntries)
            FileOutputStream(file).use { output ->
                output.write("PRTBACK1".toByteArray())
                zipFile.inputStream().use { it.copyTo(output) }
            }
            zipFile.delete()
            File(file.parent, file.name + ".test-password").writeText(password)
        }

        override fun decryptToZip(source: File, password: String, destination: File) {
            check(File(source.parent, source.name + ".test-password").readText() == password) {
                "Incorrect test password"
            }
            source.inputStream().use { input ->
                input.skip("PRTBACK1".length.toLong())
                destination.outputStream().use { input.copyTo(it) }
            }
        }
    }

    private fun manager() = BackupManager(
        context = context,
        passphraseProvider = { databaseKey.clone() },
        passphraseInstaller = { _, _ -> },
        databaseValidator = { _, _ -> true },
        databaseMigrator = { _, _ -> migratedLegacyDatabase = true },
        archiveProtector = testProtector,
    )

    @Test
    fun createBackup_encryptsZipAndIncludesDatabaseKeyForPortability() {
        val dbFile = context.getDatabasePath("personal_running_tracker.db")
        dbFile.parentFile?.mkdirs()
        dbFile.writeText("DB")

        val backup = manager().createBackup(password)
        assertTrue(backup.exists() && backup.length() > 0)
        val decrypted = File(context.cacheDir, "backup-content.zip")
        testProtector.decryptToZip(backup, password, decrypted)
        ZipFile(decrypted).use { zip ->
            assertTrue(zip.getEntry("manifest.json") != null)
            assertTrue(zip.getEntry("personal_running_tracker.db") != null)
            assertTrue(zip.getEntry("database-key.bin") != null)
        }
        decrypted.delete()
        deleteBackup(backup)
    }

    @Test
    fun restoreBackup_replacesDatabaseAndPreferencesAfterAuthentication() {
        val dbFile = context.getDatabasePath("personal_running_tracker.db")
        dbFile.parentFile?.mkdirs()
        val prefsFile = File(File(context.applicationInfo.dataDir, "shared_prefs"), "settings.xml")
        prefsFile.parentFile?.mkdirs()
        dbFile.writeText("NEW_DB_CONTENT")
        prefsFile.writeText("<map><boolean name=\"x\" value=\"true\"/></map>")
        val backup = manager().createBackup(password)

        dbFile.writeText("OLD_DB_CONTENT")
        prefsFile.writeText("old preferences")
        assertTrue(manager().restoreBackup(backup, password))
        assertEquals("NEW_DB_CONTENT", dbFile.readText())
        assertEquals("<map><boolean name=\"x\" value=\"true\"/></map>", prefsFile.readText())
        deleteBackup(backup)
    }

    @Test
    fun restoreBackup_rejectsIncorrectPasswordWithoutChangingDatabase() {
        val dbFile = context.getDatabasePath("personal_running_tracker.db")
        dbFile.parentFile?.mkdirs()
        dbFile.writeText("KEEP_ME")
        val backup = manager().createBackup(password)

        assertFalse(manager().restoreBackup(backup, "incorrect password"))
        assertEquals("KEEP_ME", dbFile.readText())
        deleteBackup(backup)
    }

    @Test
    fun restoreBackup_failsGracefullyOnMissingFile() {
        assertFalse(manager().restoreBackup(File(context.cacheDir, "missing.prtbackup"), password))
    }

    @Test
    fun restoreBackup_migratesLegacyPlaintextArchiveToEncryptedDatabase() {
        val dbFile = context.getDatabasePath("personal_running_tracker.db")
        dbFile.parentFile?.mkdirs()
        dbFile.writeText("CURRENT_DB")
        val legacy = File(context.cacheDir, "legacy-backup.zip")
        ZipOutputStream(legacy.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("personal_running_tracker.db"))
            zip.write("LEGACY_DB_CONTENT".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(
                """{"app": "Personal Running Tracker", "version": "1.0", "timestamp": 1, "databaseVersion": 1}"""
                    .toByteArray(),
            )
            zip.closeEntry()
        }

        migratedLegacyDatabase = false
        assertTrue(manager().restoreBackup(legacy, password = null))
        assertTrue(migratedLegacyDatabase)
        assertEquals("LEGACY_DB_CONTENT", dbFile.readText())
        legacy.delete()
    }

    @Test
    fun restoreBackup_blocksZipSlipPathTraversal() {
        val malicious = File(context.cacheDir, "malicious.prtbackup")
        testProtector.write(malicious, password) { zip: ZipOutputStream ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write("Personal Running Tracker \"formatVersion\": 2".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("prefs/../../evil.xml"))
            zip.write("<pwn/>".toByteArray())
            zip.closeEntry()
        }

        assertFalse(manager().restoreBackup(malicious, password))
        assertFalse(File(context.applicationInfo.dataDir, "evil.xml").exists())
        deleteBackup(malicious)
    }

    private fun deleteBackup(file: File) {
        file.delete()
        File(file.parent, file.name + ".test-password").delete()
    }
}
