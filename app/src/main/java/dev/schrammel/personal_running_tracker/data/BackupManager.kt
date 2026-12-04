package dev.schrammel.personal_running_tracker.data

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class BackupManager(
    private val context: Context,
    private val passphraseProvider: (Context) -> ByteArray = DatabaseKeyManager::getPassphrase,
    private val passphraseInstaller: (Context, ByteArray) -> Unit = DatabaseKeyManager::installPassphrase,
    private val databaseValidator: (File, ByteArray) -> Boolean = DatabaseEncryption::canOpenEncryptedDatabase,
    private val databaseMigrator: (File, ByteArray) -> Unit = { database, key ->
        DatabaseEncryption.encryptRestoredDatabase(context, database, key)
    },
    private val archiveProtector: BackupArchiveProtector = PasswordProtectedArchive,
) {
    private val dbFile = context.getDatabasePath(DATABASE_NAME)
    private val backupDir = File(context.noBackupFilesDir, "exports/backups")

    init {
        check(backupDir.exists() || backupDir.mkdirs()) { "Could not create the private backup directory." }
    }

    /** Creates an authenticated, password-protected backup in app-private storage. */
    fun createBackup(password: String): File {
        val timestamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val backupFile = File(backupDir, "backup_${timestamp}_${UUID.randomUUID()}.prtbackup")
        val passphrase = passphraseProvider(context)
        try {
            archiveProtector.write(backupFile, password) { zip ->
                check(dbFile.isFile) { "The running history database does not exist." }
                for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                    val file = File(dbFile.parentFile, dbFile.name + suffix)
                    if (file.isFile) addFile(zip, file, file.name)
                }

                // This key is protected by the outer backup password and re-wrapped by
                // the receiving device's Android Keystore when the backup is restored.
                zip.putNextEntry(ZipEntry(KEY_ENTRY))
                zip.write(passphrase)
                zip.closeEntry()
                passphrase.fill(0)

                val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
                prefsDir.listFiles()?.filter { it.isFile && it.extension == "xml" && it.name != KEY_PREFS_FILE }
                    ?.sortedBy { it.name }
                    ?.forEach { addFile(zip, it, "prefs/${it.name}") }

                zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                zip.write(createManifest().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        } finally {
            passphrase.fill(0)
        }
        return backupFile
    }

    /** Replaces local state only after password authentication, archive validation, and DB validation. */
    fun restoreBackup(backupFile: File, password: String? = null): Boolean {
        if (!backupFile.isFile) return false
        val encryptedArchive = PasswordProtectedArchive.isEncryptedArchive(backupFile)
        if (encryptedArchive && password == null) return false
        val stage = File(context.cacheDir, "restore-${UUID.randomUUID()}")
        val decryptedZip = File(context.cacheDir, "restore-${UUID.randomUUID()}.zip")
        if (!stage.mkdirs()) return false

        return try {
            if (encryptedArchive) {
                archiveProtector.decryptToZip(backupFile, requireNotNull(password), decryptedZip)
            } else {
                backupFile.copyTo(decryptedZip, overwrite = true)
            }
            val stagedFiles = extractAndValidate(decryptedZip, stage, allowLegacy = !encryptedArchive)
            val database = stagedFiles[DATABASE_NAME] ?: return false
            val keyFile = stagedFiles[KEY_ENTRY]
            val passphrase = if (keyFile != null) {
                keyFile.readBytes()
            } else {
                require(!encryptedArchive) { "Encrypted backup is missing its database key." }
                passphraseProvider(context).also { databaseMigrator(database, it) }
            }
            try {
                if (!databaseValidator(database, passphrase)) return false
                installStagedFiles(stagedFiles, passphrase, stage)
            } finally {
                passphrase.fill(0)
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            decryptedZip.delete()
            stage.deleteRecursively()
        }
    }

    fun listBackups(): List<File> = backupDir.listFiles()
        ?.filter { it.isFile && it.extension == "prtbackup" }
        ?.sortedByDescending { it.lastModified() }
        .orEmpty()

    private fun extractAndValidate(zipFile: File, stage: File, allowLegacy: Boolean): Map<String, File> {
        val result = linkedMapOf<String, File>()
        var totalBytes = 0L
        var entryCount = 0
        var sawManifest = false
        var legacyManifest = false
        val seenEntries = mutableSetOf<String>()
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                entryCount++
                require(entryCount <= MAX_ENTRY_COUNT) { "Backup contains too many files." }
                require(!entry.isDirectory) { "Backup contains an unexpected directory entry." }
                require(seenEntries.add(entry.name)) { "Backup contains duplicate entries." }

                if (entry.name == MANIFEST_ENTRY) {
                    require(entry.size in 1..16_384) { "Backup manifest is too large." }
                    val manifest = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                    require(manifest.contains(APP_NAME)) { "Unsupported backup manifest." }
                    val current = manifest.contains("\"formatVersion\": 2")
                    legacyManifest = !current && manifest.contains("\"version\": \"1.0\"")
                    require(current || (allowLegacy && legacyManifest)) { "Unsupported backup manifest." }
                    sawManifest = true
                    continue
                }

                val stagedName = when {
                    entry.name == KEY_ENTRY -> KEY_ENTRY
                    entry.name in DATABASE_ENTRIES -> entry.name
                    entry.name.startsWith("prefs/") -> {
                        val fileName = entry.name.removePrefix("prefs/")
                        require(fileName.isNotBlank() && '/' !in fileName && '\\' !in fileName && fileName.endsWith(".xml")) {
                            "Backup contains an invalid preference path."
                        }
                        entry.name
                    }
                    else -> throw IllegalArgumentException("Backup contains an unsupported file.")
                }
                val target = safeTarget(File(stage, stagedName), stage)
                    ?: throw SecurityException("Blocked path traversal in backup.")
                target.parentFile?.let { require(it.exists() || it.mkdirs()) { "Could not stage backup contents." } }
                val bytes = zip.getInputStream(entry).use { input ->
                    FileOutputStream(target).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var entryBytes = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            entryBytes += count
                            totalBytes += count
                            require(entryBytes <= MAX_ENTRY_BYTES && totalBytes <= MAX_ARCHIVE_BYTES) {
                                "Backup expands beyond the supported size limit."
                            }
                            output.write(buffer, 0, count)
                        }
                        entryBytes
                    }
                }
                if (stagedName == KEY_ENTRY) require(bytes in 16..256) { "Invalid database key material." }
                result[stagedName] = target
            }
        }
        require(sawManifest) { "Backup manifest is missing." }
        require(result.containsKey(DATABASE_NAME)) { "Backup database is missing." }
        require(result.containsKey(KEY_ENTRY) || (allowLegacy && legacyManifest)) { "Backup key material is missing." }
        return result
    }

    fun isPasswordProtectedBackup(file: File): Boolean =
        PasswordProtectedArchive.isEncryptedArchive(file)

    private fun installStagedFiles(staged: Map<String, File>, passphrase: ByteArray, stage: File) {
        AppDatabase.closeInstance()
        val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
        require(prefsDir.exists() || prefsDir.mkdirs()) { "Could not open application preferences." }
        val keyPrefs = File(prefsDir, KEY_PREFS_FILE)
        val oldKey = runCatching { passphraseProvider(context) }.getOrNull()
        val existingPrefs = prefsDir.listFiles()?.filter {
            it.isFile && it.extension == "xml" && it.name != KEY_PREFS_FILE
        }.orEmpty()
        val stagedPrefs = staged.filterKeys { it.startsWith("prefs/") }
        val dbTargets = DATABASE_ENTRIES.map { File(dbFile.parentFile, it) }
        val prefsTargets = (existingPrefs + stagedPrefs.keys.map { File(prefsDir, it.removePrefix("prefs/")) }).distinct()
        val targets = (dbTargets + prefsTargets + keyPrefs).distinct()
        val rollbackDir = File(stage, "rollback").apply { check(mkdirs()) }
        val existingTargets = targets.filter { it.exists() }.associateWith { target ->
            val snapshot = File(rollbackDir, UUID.randomUUID().toString())
            target.copyTo(snapshot, overwrite = true)
            snapshot
        }

        try {
            dbTargets.forEach { if (it.exists()) check(it.delete()) { "Could not replace the current database." } }
            staged.filterKeys { it in DATABASE_ENTRIES }.forEach { (name, source) ->
                source.copyTo(File(dbFile.parentFile, name), overwrite = true)
            }

            existingPrefs.forEach { if (it.exists()) check(it.delete()) { "Could not replace application preferences." } }
            stagedPrefs.forEach { (name, source) ->
                source.copyTo(File(prefsDir, name.removePrefix("prefs/")), overwrite = true)
            }
            passphraseInstaller(context, passphrase)
            AppDatabase.closeInstance()
        } catch (error: Exception) {
            targets.forEach { it.delete() }
            existingTargets.forEach { (target, snapshot) -> snapshot.copyTo(target, overwrite = true) }
            oldKey?.let { runCatching { passphraseInstaller(context, it) } }
            oldKey?.fill(0)
            throw error
        }
        oldKey?.fill(0)
    }

    private fun addFile(zip: ZipOutputStream, file: File, entryName: String) {
        zip.putNextEntry(ZipEntry(entryName))
        FileInputStream(file).use { it.copyTo(zip) }
        zip.closeEntry()
    }

    private fun safeTarget(candidate: File, baseDir: File): File? {
        val canonicalBase = baseDir.canonicalFile
        val canonical = candidate.canonicalFile
        return canonical.takeIf {
            it.path.startsWith(canonicalBase.path + File.separator) && it.path != canonicalBase.path
        }
    }

    private fun createManifest(): String = """{
        |  "app": "$APP_NAME",
        |  "formatVersion": 2,
        |  "createdAt": ${System.currentTimeMillis()},
        |  "databaseVersion": 5
        |}""".trimMargin()

    private companion object {
        const val APP_NAME = "Personal Running Tracker"
        const val DATABASE_NAME = "personal_running_tracker.db"
        const val MANIFEST_ENTRY = "manifest.json"
        const val KEY_ENTRY = "database-key.bin"
        const val KEY_PREFS_FILE = "database_key_material.xml"
        const val MAX_ENTRY_COUNT = 10_000
        const val MAX_ENTRY_BYTES = 1_000_000_000L
        const val MAX_ARCHIVE_BYTES = 2_000_000_000L
        val DATABASE_ENTRIES = setOf(
            DATABASE_NAME,
            "$DATABASE_NAME-wal",
            "$DATABASE_NAME-shm",
            "$DATABASE_NAME-journal",
        )
    }
}
