package org.nina.app.backup

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.data.NinaRepository
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.FileSource
import org.nina.core.ReaderSettings
import org.nina.core.Snapshot
import org.nina.core.SnapshotBackup

@RunWith(AndroidJUnit4::class)
class AndroidBackupManagerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dbNames = mutableListOf<String>()
    private val repositories = mutableListOf<NinaRepository>()
    private val temporaryFiles = mutableListOf<File>()

    private fun repository(): NinaRepository {
        val name = "backup-${UUID.randomUUID()}.db"
        dbNames += name
        return NinaRepository(context, name).also { repositories += it }
    }

    @After fun clean() {
        repositories.forEach { it.close() }
        dbNames.forEach(context::deleteDatabase)
        temporaryFiles.forEach { it.delete() }
    }

    @Test fun binaryTextAndCoverRoundTripAndRepeatedImportReusePrivateFile() = runBlocking {
        val original = repository()
        val bytes = "שלום נינה, זהו ספר לגיבוי".toByteArray(Charsets.UTF_8)
        val hash = sha256(bytes)
        val book = Book(title = "ספר מגובה", format = BookFormat.TXT, contentVersion = hash)
        val sourceFile = File(context.cacheDir, "${UUID.randomUUID()}.txt").apply { writeBytes(bytes) }
        temporaryFiles += sourceFile
        val source = FileSource(bookId = book.id, uri = Uri.fromFile(sourceFile).toString(), sha256 = hash,
            size = bytes.size.toLong(), available = true)
        original.importSnapshot(Snapshot(books = listOf(book), sources = listOf(source)), true)
        val cover = File(context.filesDir, "covers/${book.id}.jpg")
        cover.parentFile!!.mkdirs()
        cover.writeBytes(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 2, 0xff.toByte(), 0xd9.toByte()))
        temporaryFiles += cover

        val archive = ByteArrayOutputStream()
        AndroidBackupManager(context, original).export(BackupOptions(includeBookFiles = true), archive)
        assertTrue(cover.delete())
        val restored = repository()
        val manager = AndroidBackupManager(context, restored)
        val validated = SnapshotBackup.readBundle(ByteArrayInputStream(archive.toByteArray()), context.cacheDir)
        validated.use {
            assertEquals(2, it.attachments.size)
            manager.`import`(it, true)
            val first = restored.snapshot()
            val privateSource = first.sources.single { source -> source.available }
            assertEquals(book.id, privateSource.bookId)
            val privateFile = File(Uri.parse(privateSource.uri).path!!)
            temporaryFiles += privateFile
            temporaryFiles += privateFile.parentFile!!
            assertEquals(bytes.toList(), privateFile.readBytes().toList())
            assertEquals(listOf(0xff.toByte(), 0xd8.toByte(), 1, 2, 0xff.toByte(), 0xd9.toByte()), cover.readBytes().toList())
            manager.`import`(it, false)
            val second = restored.snapshot()
            assertEquals(1, second.books.count { entry -> entry.id == book.id })
            assertEquals(1, second.sources.count { entry -> entry.available && entry.bookId == book.id })
            assertEquals(privateSource.id, second.sources.single { entry -> entry.available }.id)
            assertEquals(privateSource.uri, second.sources.single { entry -> entry.available }.uri)
        }
    }

    @Test fun omittedSettingsKeepDestinationPreferences() = runBlocking {
        val original = repository()
        val ownSettings = ReaderSettings(fontSizeSp = 30f)
        original.importSnapshot(Snapshot(settings = ownSettings), true)
        val archive = ByteArrayOutputStream()
        AndroidBackupManager(context, original).export(BackupOptions(includeSettings = false), archive)
        val restored = repository()
        val destinationSettings = ReaderSettings(fontSizeSp = 18f)
        restored.updateSettings(destinationSettings)
        SnapshotBackup.readBundle(ByteArrayInputStream(archive.toByteArray()), context.cacheDir).use { validated ->
            assertFalse(validated.snapshot.settingsIncluded)
            AndroidBackupManager(context, restored).`import`(validated, true)
        }
        assertEquals(destinationSettings, restored.snapshot().settings)
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
