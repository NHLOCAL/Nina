package org.nina.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class SnapshotBackupTest {
    private val book = Book(title = "ספר עברי")
    private val snapshot = Snapshot(books = listOf(book), sessions = listOf(ReadingSession(bookId = book.id, deviceId = "test", startedAt = 10, endedAt = 20, activeMillis = 10)))

    private fun bytes() = ByteArrayOutputStream().also { SnapshotBackup.write(snapshot, it) }.toByteArray()
    private fun entries(bytes: ByteArray): Map<String, ByteArray> = buildMap {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                put(entry.name, zip.readBytes())
            }
        }
    }
    private fun zip(entries: Map<String, ByteArray>) = ByteArrayOutputStream().also { output ->
        ZipOutputStream(output).use { zip -> entries.forEach { (name, data) -> zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() } }
    }.toByteArray()

    @Test fun `backup round trip includes schema and stable ids without closing caller stream`() {
        val output = object : ByteArrayOutputStream() { var closed = false; override fun close() { closed = true } }
        SnapshotBackup.write(snapshot, output)
        assertFalse(output.closed)
        assertEquals(setOf("manifest.json", "data.json"), entries(output.toByteArray()).keys)
        assertEquals(snapshot, SnapshotBackup.read(ByteArrayInputStream(output.toByteArray())))
    }

    @Test fun `corrupt data checksum rejected before restore`() {
        val changed = entries(bytes()).toMutableMap()
        changed["data.json"] = changed.getValue("data.json").toString(Charsets.UTF_8).replace("ספר עברי", "נזק").toByteArray()
        assertThrows(BackupException::class.java) { SnapshotBackup.read(ByteArrayInputStream(zip(changed))) }
    }

    @Test fun `unknown paths and traversal rejected`() {
        for (path in listOf("../escape", "/data.json", "folder/data.json", "unexpected.txt")) {
            val changed = entries(bytes()).toMutableMap()
            changed[path] = byteArrayOf(1)
            assertThrows(BackupException::class.java) { SnapshotBackup.read(ByteArrayInputStream(zip(changed))) }
        }
    }

    @Test fun `future schema and dangling records rejected on export`() {
        assertThrows(BackupException::class.java) { SnapshotBackup.write(snapshot.copy(schemaVersion = 2), ByteArrayOutputStream()) }
        assertThrows(BackupException::class.java) { SnapshotBackup.write(snapshot.copy(sessions = listOf(ReadingSession(bookId = Book().id, deviceId = "test"))), ByteArrayOutputStream()) }
    }

    @Test fun `archive bombs and malformed archive rejected`() {
        val changed = entries(bytes()).toMutableMap()
        changed["data.json"] = ByteArray(8 * 1024 * 1024 + 1)
        assertThrows(BackupException::class.java) { SnapshotBackup.read(ByteArrayInputStream(zip(changed))) }
        assertThrows(BackupException::class.java) { SnapshotBackup.read(ByteArrayInputStream(byteArrayOf(1, 2, 3))) }
    }

    @Test fun `truncated zip central directory rejected even when local data is complete`() {
        val complete = bytes()
        assertThrows(BackupException::class.java) { SnapshotBackup.read(ByteArrayInputStream(complete.copyOf(complete.size - 22))) }
    }

    @Test fun `invalid numerical settings and duplicate stable ids rejected`() {
        assertThrows(BackupException::class.java) { SnapshotBackup.write(snapshot.copy(settings = ReaderSettings(inactivityTimeoutMillis = 1)), ByteArrayOutputStream()) }
        assertThrows(BackupException::class.java) { SnapshotBackup.write(snapshot.copy(books = listOf(book, book)), ByteArrayOutputStream()) }
        assertThrows(BackupException::class.java) { SnapshotBackup.write(snapshot.copy(positions = listOf(ReadingPosition(book.id, "A", progression = Double.NaN))), ByteArrayOutputStream()) }
    }

    @Test fun `backup rejects text weights outside the font range`() {
        for (weight in listOf(0, 99, 901, Int.MAX_VALUE)) {
            assertThrows(BackupException::class.java) {
                SnapshotBackup.write(snapshot.copy(settings = ReaderSettings(fontWeight = weight)), ByteArrayOutputStream())
            }
        }
    }

    @Test fun `backup preserves integer text weights independently of PDF contrast`() {
        for (weight in listOf(100, 301, 400, 700, 900)) {
            val original = snapshot.copy(settings = ReaderSettings(fontWeight = weight, contrast = 2f))
            val output = ByteArrayOutputStream()
            SnapshotBackup.write(original, output)
            assertEquals(original, SnapshotBackup.read(ByteArrayInputStream(output.toByteArray())))
        }
    }
}
