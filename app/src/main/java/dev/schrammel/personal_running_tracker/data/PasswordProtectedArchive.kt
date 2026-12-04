package dev.schrammel.personal_running_tracker.data

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.SecureRandom
import javax.crypto.Mac
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

interface BackupArchiveProtector {
    fun write(file: File, password: String, addEntries: (ZipOutputStream) -> Unit)
    fun decryptToZip(source: File, password: String, destination: File)
}

/** AES-GCM authenticated ZIP envelope for local exports and full backups. */
internal object PasswordProtectedArchive : BackupArchiveProtector {
    private val MAGIC = "PRTBACK1".toByteArray(Charsets.US_ASCII)
    private const val VERSION = 1
    private const val ITERATIONS = 256_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    fun requireStrongPassword(password: String) {
        require(password.length >= 12) { "Use a backup password with at least 12 characters." }
        require(password.any { it.isUpperCase() }) { "Include at least one uppercase letter." }
        require(password.any { it.isLowerCase() }) { "Include at least one lowercase letter." }
        require(password.any { it.isDigit() }) { "Include at least one number." }
        require(password.any { !it.isLetterOrDigit() }) { "Include at least one special character (e.g. !@#$%)." }
        require(password.none { it.isWhitespace() }) { "Spaces are not allowed in the backup password." }
    }

    /** Rough 0..1 strength estimate for the UI hint. Not a security guarantee. */
    fun strengthHint(password: String): String {
        if (password.isEmpty()) return "Empty"
        var classes = 0
        if (password.any { it.isLowerCase() }) classes++
        if (password.any { it.isUpperCase() }) classes++
        if (password.any { it.isDigit() }) classes++
        if (password.any { !it.isLetterOrDigit() }) classes++
        val lengthScore = (password.length.coerceAtMost(24) / 24.0)
        val classScore = classes / 4.0
        val score = 0.5 * lengthScore + 0.5 * classScore
        return when {
            score < 0.4 -> "Weak"
            score < 0.7 -> "Fair"
            else -> "Strong"
        }
    }

    fun isEncryptedArchive(file: File): Boolean {
        if (!file.isFile || file.length() < MAGIC.size) return false
        val header = ByteArray(MAGIC.size)
        FileInputStream(file).use { input ->
            if (input.read(header) != header.size) return false
        }
        return header.contentEquals(MAGIC)
    }

    override fun write(file: File, password: String, addEntries: (ZipOutputStream) -> Unit) {
        requireStrongPassword(password)
        file.parentFile?.let { check(it.exists() || it.mkdirs()) { "Could not create backup directory." } }
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val iv = ByteArray(IV_BYTES).also(SecureRandom()::nextBytes)
        val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, iv)
        val header = DataOutputStream(BufferedOutputStream(FileOutputStream(file)))
        header.write(MAGIC)
        header.writeInt(VERSION)
        header.writeInt(ITERATIONS)
        header.write(salt)
        header.write(iv)
        header.flush()

        try {
            ZipOutputStream(BufferedOutputStream(CipherOutputStream(header, cipher))).use(addEntries)
        } catch (error: Exception) {
            file.delete()
            throw error
        } finally {
            salt.fill(0)
            iv.fill(0)
        }
    }

    /** Decrypts and authenticates the complete archive before its contents are used. */
    override fun decryptToZip(source: File, password: String, destination: File) {
        requireStrongPassword(password)
        val input = DataInputStream(BufferedInputStream(FileInputStream(source)))
        try {
            val magic = ByteArray(MAGIC.size)
            input.readFully(magic)
            require(magic.contentEquals(MAGIC)) { "This is not a running tracker backup." }
            require(input.readInt() == VERSION) { "Unsupported backup format." }
            val iterations = input.readInt()
            require(iterations in 100_000..1_000_000) { "Invalid backup key derivation settings." }
            val salt = ByteArray(SALT_BYTES).also(input::readFully)
            val iv = ByteArray(IV_BYTES).also(input::readFully)
            val cipher = cipher(Cipher.DECRYPT_MODE, password, salt, iv, iterations)
            FileOutputStream(destination).use { output ->
                val encrypted = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(encrypted)
                    if (count < 0) break
                    cipher.update(encrypted, 0, count)?.let(output::write)
                }
                cipher.doFinal().let(output::write)
            }
            salt.fill(0)
            iv.fill(0)
        } catch (error: Exception) {
            destination.delete()
            throw error
        } finally {
            input.close()
        }
    }

    private fun cipher(mode: Int, password: String, salt: ByteArray, iv: ByteArray, iterations: Int = ITERATIONS): Cipher {
        val passwordBytes = password.toByteArray(Charsets.UTF_8)
        val keyBytes = pbkdf2HmacSha256(passwordBytes, salt, iterations)
        passwordBytes.fill(0)
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            keyBytes.fill(0)
        }
    }

    private fun pbkdf2HmacSha256(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val firstBlock = salt + byteArrayOf(0, 0, 0, 1)
        var u = mac.doFinal(firstBlock)
        val derived = u.clone()
        repeat(iterations - 1) {
            u = mac.doFinal(u)
            for (index in derived.indices) derived[index] = (derived[index].toInt() xor u[index].toInt()).toByte()
        }
        u.fill(0)
        firstBlock.fill(0)
        return derived.copyOf(KEY_BITS / 8).also { derived.fill(0) }
    }
}
