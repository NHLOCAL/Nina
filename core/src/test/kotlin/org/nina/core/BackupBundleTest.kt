package org.nina.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupBundleTest {
    @get:Rule val folder = TemporaryFolder()
    private val book = Book(title = "Bundled text", format = BookFormat.TXT)
    private val snapshot = Snapshot(books = listOf(book))
    private val body = "A text book שלום".toByteArray()
    private val cover = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 2, 0xff.toByte(), 0xd9.toByte())
    private fun attachment(type: BackupAttachmentType, bytes: ByteArray) = BackupAttachment(book.id, type) { ByteArrayInputStream(bytes) }
    private fun bundle(attachments: List<BackupAttachment> = listOf(attachment(BackupAttachmentType.BOOK, body))): ByteArray =
        ByteArrayOutputStream().also { SnapshotBackup.writeBundle(snapshot, attachments, it) }.toByteArray()
    private fun entries(bytes: ByteArray): MutableMap<String, ByteArray> = linkedMapOf<String, ByteArray>().also { output ->
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) { val entry = zip.nextEntry ?: break; output[entry.name] = zip.readBytes() }
        }
    }
    private fun zip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { output ->
        ZipOutputStream(output).use { zip -> entries.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() } }
    }.toByteArray()
    private fun root() = folder.newFolder()

    @Test fun `bundle includes books and covers with stable paths and cleans only its own batch`() {
        val root = root()
        val unrelated = File(root, "keep.txt").apply { writeText("keep") }
        val bytes = bundle(listOf(attachment(BackupAttachmentType.COVER, cover), attachment(BackupAttachmentType.BOOK, body)))
        val validated = SnapshotBackup.readBundle(ByteArrayInputStream(bytes), root)
        assertEquals(snapshot, validated.snapshot)
        assertEquals(setOf("covers/${book.id}.jpg", "books/${book.id}.txt"), validated.attachments.map { it.manifest.path }.toSet())
        assertArrayEquals(body, validated.attachments.single { it.manifest.type == BackupAttachmentType.BOOK }.stagedFile.readBytes())
        assertArrayEquals(cover, validated.attachments.single { it.manifest.type == BackupAttachmentType.COVER }.stagedFile.readBytes())
        assertTrue(validated.attachments.all { it.manifest.sha256.length == 64 && it.stagedFile.isFile })
        val batch = validated.stagingBatch
        validated.close()
        validated.close()
        assertFalse(batch.exists())
        assertEquals("keep", unrelated.readText())
    }

    @Test fun `old metadata zip remains importable without attachments`() {
        val old = ByteArrayOutputStream().also { SnapshotBackup.write(snapshot, it) }.toByteArray()
        SnapshotBackup.readBundle(ByteArrayInputStream(old), root()).use { validated ->
            assertEquals(snapshot, validated.snapshot)
            assertTrue(validated.attachments.isEmpty())
        }
        assertEquals(snapshot, SnapshotBackup.read(ByteArrayInputStream(old)))
    }

    @Test fun `reimport creates separate staging batches and does not duplicate stable snapshot ids`() {
        val bytes = bundle()
        val root = root()
        SnapshotBackup.readBundle(ByteArrayInputStream(bytes), root).use { first ->
            SnapshotBackup.readBundle(ByteArrayInputStream(bytes), root).use { second ->
                assertNotEquals(first.stagingBatch, second.stagingBatch)
                assertEquals(first.attachments.map { it.manifest }, second.attachments.map { it.manifest })
                val merged = SyncReducer.merge(first.snapshot, second.snapshot, includeAnnotations = true)
                assertEquals(listOf(book), merged.books)
            }
            assertTrue(first.attachments.single().stagedFile.exists())
        }
        assertTrue(root.listFiles().isNullOrEmpty())
    }

    @Test fun `corrupt attachment checksum rejected and only own staging batch removed`() {
        val files = entries(bundle())
        files["books/${book.id}.txt"] = ByteArray(body.size) { 42 }
        val root = root()
        File(root, "keep").writeText("keep")
        assertThrows(BackupException::class.java) { SnapshotBackup.readBundle(ByteArrayInputStream(zip(files)), root) }
        assertEquals(listOf("keep"), root.list()?.toList())
    }

    @Test fun `unexpected paths and unknown book attachments rejected`() {
        for (path in listOf("../escape.txt", "/books/${book.id}.txt", "books/${book.id}.exe", "covers/${book.id}.png", "books/${Book().id}.txt")) {
            val files = entries(bundle())
            files[path] = byteArrayOf(1)
            val root = root()
            assertThrows(BackupException::class.java) { SnapshotBackup.readBundle(ByteArrayInputStream(zip(files)), root) }
            assertTrue(root.listFiles().isNullOrEmpty())
        }
    }

    @Test fun `future backup format and truncated archive rejected`() {
        val files = entries(bundle())
        val manifest = Json.parseToJsonElement(files.getValue("manifest.json").toString(Charsets.UTF_8)).jsonObject.toMutableMap()
        manifest["backupFormatVersion"] = JsonPrimitive(3)
        files["manifest.json"] = JsonObject(manifest).toString().toByteArray()
        assertThrows(BackupException::class.java) { SnapshotBackup.readBundle(ByteArrayInputStream(zip(files)), root()) }
        val complete = bundle()
        assertThrows(BackupException::class.java) { SnapshotBackup.readBundle(ByteArrayInputStream(complete.copyOf(complete.size - 22)), root()) }
    }

    @Test fun `lower test limits enforce per file total size and entry count on export and import`() {
        val small = BackupBundleLimits(maxAttachmentBytes = 4, maxTotalAttachmentBytes = 6, maxArchiveBytes = 100_000, maxAttachments = 1)
        assertThrows(BackupException::class.java) { SnapshotBackup.writeBundle(snapshot, listOf(attachment(BackupAttachmentType.BOOK, body)), ByteArrayOutputStream(), small) }
        val files = bundle()
        assertThrows(BackupException::class.java) { SnapshotBackup.readBundle(ByteArrayInputStream(files), root(), small) }
        val two = listOf(attachment(BackupAttachmentType.BOOK, byteArrayOf(1, 2, 3, 4)), attachment(BackupAttachmentType.COVER, byteArrayOf(1, 2, 3, 4)))
        assertThrows(BackupException::class.java) { SnapshotBackup.writeBundle(snapshot, two, ByteArrayOutputStream(), small.copy(maxAttachments = 2)) }
        assertThrows(BackupException::class.java) { SnapshotBackup.writeBundle(snapshot, two, ByteArrayOutputStream(), small) }
    }

    @Test fun `stream export opens attachments once closes inputs and leaves output open`() {
        var opened = 0
        var closed = false
        val attachment = BackupAttachment(book.id, BackupAttachmentType.BOOK) {
            opened++
            object : ByteArrayInputStream(body) { override fun close() { closed = true; super.close() } }
        }
        val output = object : ByteArrayOutputStream() { var closed = false; override fun close() { closed = true; super.close() } }
        SnapshotBackup.writeBundle(snapshot, listOf(attachment), output)
        assertEquals(1, opened)
        assertTrue(closed)
        assertFalse(output.closed)
    }

    @Test fun `duplicate attachment descriptors rejected before writing any bytes`() {
        val attachment = attachment(BackupAttachmentType.BOOK, body)
        val output = ByteArrayOutputStream()
        assertThrows(BackupException::class.java) { SnapshotBackup.writeBundle(snapshot, listOf(attachment, attachment), output) }
        assertEquals(0, output.size())
    }

    @Test fun `duplicate archive names rejected even when central and local headers agree`() {
        val first = "books/${book.id}.txt"
        val second = "books/${Book().id}.txt"
        val files = entries(bundle())
        files[second] = body
        val original = zip(files)
        val malicious = replaceAscii(original, second, first)
        assertThrows(BackupException::class.java) { SnapshotBackup.readBundle(ByteArrayInputStream(malicious), root()) }
    }

    @Test fun `manual book dates validate and old records retain nullable date defaults`() {
        assertThrows(BackupException::class.java) { SnapshotBackup.validateSnapshot(snapshot.copy(books = listOf(book.copy(startedAt = -1)))) }
        assertThrows(BackupException::class.java) { SnapshotBackup.validateSnapshot(snapshot.copy(books = listOf(book.copy(startedAt = 20, finishedAt = 10)))) }
        SnapshotBackup.validateSnapshot(snapshot.copy(books = listOf(book.copy(startedAt = 10, finishedAt = 20))))
        assertNull(Json.decodeFromString<Book>("{}").startedAt)
        assertNull(Json.decodeFromString<Book>("{}").finishedAt)
    }

    private fun replaceAscii(bytes: ByteArray, old: String, new: String): ByteArray {
        val needle = old.toByteArray(Charsets.US_ASCII)
        val replacement = new.toByteArray(Charsets.US_ASCII)
        require(needle.size == replacement.size)
        val output = bytes.copyOf()
        var index = 0
        while (index <= output.size - needle.size) {
            if (needle.indices.all { output[index + it] == needle[it] }) { replacement.copyInto(output, index); index += needle.size }
            else index++
        }
        return output
    }
}
