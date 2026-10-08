package org.nina.app.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import org.nina.app.documents.Documents
import org.nina.app.documents.LibraryScanner
import org.nina.core.*

@RunWith(AndroidJUnit4::class)
class LocalDataTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var repository: NinaRepository
    private lateinit var dbName: String
    @Before fun before() { dbName = "test-${UUID.randomUUID()}.db"; repository = NinaRepository(context, dbName) }
    @After fun after() { repository.close(); context.deleteDatabase(dbName) }

    @Test fun repeatedBackupRestoresOneSessionAndAuthorEditPreservesDuration() = runBlocking {
        val book = Book(title = "ספר מקומי", author = "מחבר ראשון")
        val session = ReadingSession(bookId = book.id, deviceId = repository.deviceId, startedAt = 1000, endedAt = 61000, activeMillis = 60000)
        val snapshot = Snapshot(books = listOf(book), sessions = listOf(session))
        repository.importSnapshot(snapshot); repository.importSnapshot(snapshot)
        Assert.assertEquals(1, repository.snapshot().sessions.size)
        repository.updateBook(book.copy(author = "מחבר חדש", metadataEdited = true))
        Assert.assertEquals("מחבר חדש", repository.book(book.id)?.author)
        Assert.assertEquals(60000L, repository.snapshot().sessions.single().activeMillis)
    }

    @Test fun futureBackupRejectedBeforeAnyExistingRecordsChange() = runBlocking {
        val book = Book(title = "נתון מוגן")
        repository.updateBook(book)
        val before = repository.snapshot()
        Assert.assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.importSnapshot(Snapshot(schemaVersion = 99), true) } }
        Assert.assertEquals(before, repository.snapshot())
    }

    @Test fun hiddenBookRetainsPositionAnnotationAndSession() = runBlocking {
        val book = Book(title = "לא למחיקה פיזית")
        repository.updateBook(book)
        repository.savePosition(book.id, "{\"page\":2}", .4)
        repository.addAnnotation(book.id, AnnotationType.NOTE, "ציטוט", "מחשבה", "{\"page\":2}")
        repository.removeBook(book.id)
        Assert.assertTrue(repository.book(book.id)!!.hidden)
        Assert.assertEquals(1, repository.snapshot().annotations.size)
        Assert.assertEquals(.4, repository.position(book.id)!!.progression, .001)
    }

    @Test fun identityHashRelinksRenamedCopyAndReimportUnhidesWithoutLosingHistory() = runBlocking {
        val first = File(context.cacheDir, "identity-a.txt").apply { writeText("ספר בדיקה ייחודי עם ניקוד שָׁלוֹם") }
        val copy = File(context.cacheDir, "identity-b.txt").apply { writeBytes(first.readBytes()) }
        val scanner = LibraryScanner(context, repository)
        val a = scanner.importFile(Uri.fromFile(first), first.name)
        repository.savePosition(a.id, "position", .3)
        val b = scanner.importFile(Uri.fromFile(copy), copy.name)
        Assert.assertEquals(a.id, b.id)
        Assert.assertEquals(1, repository.snapshot().books.size)
        Assert.assertEquals(2, repository.sources(a.id).size)
        repository.removeBook(a.id)
        scanner.importFile(Uri.fromFile(first), first.name)
        Assert.assertFalse(repository.book(a.id)!!.hidden)
        Assert.assertEquals(.3, repository.position(a.id)!!.progression, .001)
    }

    @Test fun ftsIgnoresHebrewMarksAndMetadataEditReindexesAuthor() = runBlocking {
        val book = Book(title = "שָׁלוֹם עולם", author = "מחבר ישן")
        repository.updateBook(book)
        Assert.assertTrue(book.id in repository.searchBooks("שלום"))
        repository.updateBook(book.copy(author = "מחבר חדש", metadataEdited = true))
        Assert.assertTrue(book.id in repository.searchBooks("חדש"))
        Assert.assertFalse(book.id in repository.searchBooks("ישן"))
    }

    @Test fun sourceLessCloudBookRelinksToStableUuidAndOldChangedSourceStaysUnavailable() = runBlocking {
        val file = File(context.cacheDir, "cloud-source.txt").apply { writeText("תוכן מקור לענן") }
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        val cloudBook = Book(title = "הספר שהוחזר מהענן", format = BookFormat.TXT, contentVersion = hash)
        repository.updateBook(cloudBook); repository.savePosition(cloudBook.id, "saved", .6)
        val scanner = LibraryScanner(context, repository)
        Assert.assertEquals(cloudBook.id, scanner.importFile(Uri.fromFile(file), file.name).id)
        Assert.assertEquals(.6, repository.position(cloudBook.id)!!.progression, .001)
        file.writeText("מהדורה שונה לחלוטין")
        val newer = scanner.importFile(Uri.fromFile(file), file.name)
        Assert.assertNotEquals(cloudBook.id, newer.id)
        Assert.assertTrue(repository.sources(cloudBook.id).none { it.available })
        Assert.assertEquals(.6, repository.position(cloudBook.id)!!.progression, .001)
    }

    @Test fun restoredNewMetadataIsCausallyJournaledAndInterruptedSessionDoesNotGrow() = runBlocking {
        val original = Book(title = "ישן", updatedAt = 1)
        repository.updateBook(original)
        val prior = repository.snapshot()
        val raw = prior.copy(books = listOf(prior.books.single().copy(title = "שחזור חדש", updatedAt = System.currentTimeMillis() + 1000)))
        repository.importSnapshot(raw)
        val result = repository.snapshot()
        Assert.assertTrue(result.operations.any { it.entity == SyncEntity.BOOK && "שחזור חדש" in it.value && it.baseOperationId != null })
        val live = ReadingSession(bookId = original.id, deviceId = repository.deviceId, startedAt = 1000, endedAt = 61000, activeMillis = 60000, finalized = false)
        repository.saveSession(live, false)
        Assert.assertTrue(repository.snapshot().operations.none { it.entity == SyncEntity.SESSION && it.entityId == live.id })
        repository.recoverInterruptedSessions()
        val recovered = repository.snapshot().sessions.single()
        Assert.assertTrue(recovered.finalized); Assert.assertEquals(60000L, recovered.activeMillis); Assert.assertEquals(61000L, recovered.endedAt)
    }

    @Test fun binaryCommitFailureRollsBackEveryDatabaseRecordAndIndex() = runBlocking {
        val existing = Book(title = "לפני שחזור", author = "מחבר מקורי")
        repository.updateBook(existing)
        val before = repository.snapshot()
        val replacement = before.copy(books = listOf(existing.copy(title = "אחרי שחזור", startedAt = 1000, finishedAt = 2000)))
        Assert.assertThrows(java.io.IOException::class.java) { runBlocking {
            repository.importSnapshot(replacement, true) { throw java.io.IOException("Simulated file commit failure") }
        } }
        Assert.assertEquals(before, repository.snapshot())
        Assert.assertTrue(existing.id in repository.searchBooks("לפני"))
        Assert.assertFalse(existing.id in repository.searchBooks("אחרי"))
    }

    @Test fun txtNikudAndDocxStructureConvertOfflineWithoutChangingSource() {
        val txt = File(context.cacheDir, "test-hebrew.txt").apply { writeText("שָׁלוֹם, Nina 2026\n\nפסקה שנייה", Charsets.UTF_8) }
        val source = txt.readBytes()
        val text = Documents.txt(context, Uri.fromFile(txt))
        Assert.assertTrue(text.text.contains("Nina 2026"))
        Assert.assertTrue(HebrewNormalizer.findAll(text.text, "שלום").isNotEmpty())
        Assert.assertArrayEquals(source, txt.readBytes())
        val docx = makeDocx("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:pPr><w:pStyle w:val="Heading1"/><w:bidi/></w:pPr><w:r><w:t>כותרת בעברית</w:t></w:r></w:p><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>טקסט מודגש</w:t></w:r></w:p><w:tbl><w:tr><w:tc><w:p><w:r><w:t>תא</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body></w:document>""")
        val parsed = Documents.docx(context, Uri.fromFile(docx), "sample.docx")
        Assert.assertTrue(parsed.html.contains("<h1 dir=\"rtl\">"))
        Assert.assertTrue(parsed.html.contains("<strong>טקסט מודגש</strong>"))
        Assert.assertEquals(listOf("כותרת בעברית"), parsed.headings)
        Assert.assertTrue(parsed.warnings.any { "טבלאות" in it })
    }

    @Test fun docxRejectsExternalEntitiesAndArchiveTraversal() {
        val unsafeXml = makeDocx("""<!DOCTYPE doc [<!ENTITY leak SYSTEM "file:///etc/passwd">]><doc>&leak;</doc>""")
        Assert.assertThrows(Exception::class.java) { Documents.docx(context, Uri.fromFile(unsafeXml), "unsafe.docx") }
        val traversal = makeDocx("<doc/>", "../word/document.xml")
        Assert.assertThrows(Exception::class.java) { Documents.docx(context, Uri.fromFile(traversal), "unsafe.docx") }
    }

    private fun makeDocx(xml: String, path: String = "word/document.xml"): File = File(context.cacheDir, "test-${UUID.randomUUID()}.docx").apply {
        outputStream().use { out -> ZipOutputStream(out).use { zip -> zip.putNextEntry(ZipEntry(path)); zip.write(xml.toByteArray(Charsets.UTF_8)); zip.closeEntry() } }
    }
}
