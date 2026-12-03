package dev.schrammel.personal_running_tracker.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class PasswordProtectedArchiveInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val password = "correct horse battery staple"

    @Test
    fun encryptsAndAuthenticatesZipContents() {
        val archive = File(context.cacheDir, "archive-test.prtbackup")
        val decrypted = File(context.cacheDir, "archive-test.zip")
        PasswordProtectedArchive.write(archive, password) { zip ->
            zip.putNextEntry(ZipEntry("runs.csv"))
            zip.write("id,distance\n1,5000".toByteArray())
            zip.closeEntry()
        }

        assertFalse(archive.readBytes().take(4).toByteArray()
            .contentEquals(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)))
        PasswordProtectedArchive.decryptToZip(archive, password, decrypted)
        ZipFile(decrypted).use { assertTrue(it.getEntry("runs.csv") != null) }
        archive.delete()
        decrypted.delete()
    }

    @Test
    fun rejectsIncorrectPassword() {
        val archive = createArchive("wrong-password.prtbackup")
        val decrypted = File(context.cacheDir, "wrong-password.zip")
        assertFalse(runCatching {
            PasswordProtectedArchive.decryptToZip(archive, "a different password", decrypted)
        }.isSuccess)
        assertFalse(decrypted.exists())
        archive.delete()
    }

    @Test
    fun rejectsModifiedCiphertext() {
        val archive = createArchive("tampered.prtbackup")
        val bytes = archive.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x01).toByte()
        archive.writeBytes(bytes)
        val decrypted = File(context.cacheDir, "tampered.zip")
        assertFalse(runCatching {
            PasswordProtectedArchive.decryptToZip(archive, password, decrypted)
        }.isSuccess)
        assertFalse(decrypted.exists())
        archive.delete()
    }

    private fun createArchive(name: String): File {
        val archive = File(context.cacheDir, name)
        PasswordProtectedArchive.write(archive, password) { zip ->
            zip.putNextEntry(ZipEntry("entry.txt"))
            zip.write("authenticated content".toByteArray())
            zip.closeEntry()
        }
        return archive
    }
}
