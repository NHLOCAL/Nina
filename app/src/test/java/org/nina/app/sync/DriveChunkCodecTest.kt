package org.nina.app.sync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.nina.core.*
import org.nina.core.Annotation

class DriveChunkCodecTest {
    private val book = Book(id = "book-1", title = "ספר בעברית")
    private fun operation(id: String = "operation-1") = SyncOperation(operationId = id, deviceId = "device-1",
        entity = SyncEntity.BOOK, entityId = book.id, value = Json.encodeToString(book))

    @Test fun deterministicIdentityIgnoresBatchOrder() {
        val first = operation("operation-1"); val second = operation("operation-2")
        assertArrayEquals(DriveChunkCodec.encode(listOf(first, second)), DriveChunkCodec.encode(listOf(second, first)))
        val chunk = DriveChunkCodec.decode(DriveChunkCodec.encode(listOf(first)))
        assertEquals(chunk.chunkId, chunk.sha256)
        assertEquals(listOf(first), chunk.operations)
    }

    @Test fun tamperedPayloadFailsChecksumBeforeReplay() {
        val encoded = DriveChunkCodec.encode(listOf(operation())).toString(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) { DriveChunkCodec.decode(encoded.replace("ספר בעברית", "ספר אחר").toByteArray(Charsets.UTF_8)) }
    }

    @Test fun newerSchemaIsRejected() {
        val encoded = DriveChunkCodec.encode(listOf(operation())).toString(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) { DriveChunkCodec.decode(encoded.replace("\"schemaVersion\":1", "\"schemaVersion\":2").toByteArray(Charsets.UTF_8)) }
    }

    @Test fun repeatedOperationsAreRejectedInsideChunk() {
        assertThrows(IllegalArgumentException::class.java) { DriveChunkCodec.encode(listOf(operation(), operation())) }
    }

    @Test fun boundedChunksPreserveAllOperations() {
        val operations = (0..520).map { operation("operation-$it") }
        val chunks = DriveChunkCodec.split(operations)
        assertEquals(3, chunks.size)
        assertEquals(operations.map { it.operationId }.toSet(), chunks.flatMap { DriveChunkCodec.decode(it).operations }.map { it.operationId }.toSet())
        assertTrue(chunks.all { it.size <= DriveChunkCodec.MAX_BYTES })
    }

    @Test fun annotationsAndLocalFileUrisAreExcludedByDefault() {
        val annotation = Annotation(id = "note-1", bookId = book.id, note = "private note")
        val noteOp = SyncOperation(operationId = "note-operation", deviceId = "device-1", entity = SyncEntity.ANNOTATION,
            entityId = annotation.id, value = Json.encodeToString(annotation))
        val snapshot = Snapshot(books = listOf(book), sources = listOf(FileSource(bookId = book.id, uri = "content://secret-book")),
            annotations = listOf(annotation), operations = listOf(noteOp), conflicts = listOf(SyncConflict(SyncEntity.ANNOTATION, annotation.id, "record", listOf(noteOp))))
        val journal = DriveChunkCodec.journal(snapshot, includeAnnotations = false)
        val text = DriveChunkCodec.encode(journal).toString(Charsets.UTF_8)
        assertFalse(text.contains("private note")); assertFalse(text.contains("content://"))
        assertTrue(journal.all { it.entity != SyncEntity.ANNOTATION })
        assertTrue(DriveChunkCodec.journal(snapshot, true).any { it.entity == SyncEntity.ANNOTATION })
    }

    @Test fun freshDeviceReconstructsJournalAndReplayIsIdempotent() {
        val position = ReadingPosition(bookId = book.id, deviceId = "device-1", progression = 0.6)
        val session = ReadingSession(id = "session-1", bookId = book.id, deviceId = "device-1", startedAt = 10, endedAt = 110, activeMillis = 100)
        val source = Snapshot(books = listOf(book), positions = listOf(position), sessions = listOf(session))
        val operations = DriveChunkCodec.journal(source, false)
        val restored = SyncReducer.apply(Snapshot(), operations)
        assertEquals(source.books, restored.books); assertEquals(source.positions, restored.positions); assertEquals(source.sessions, restored.sessions)
        assertEquals(restored, SyncReducer.apply(restored, operations))
        assertEquals(operations, DriveChunkCodec.journal(source, false))
    }

    @Test fun oversizedAndMalformedUtf8DownloadsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { DriveChunkCodec.decode(ByteArray(DriveChunkCodec.MAX_BYTES + 1)) }
        assertThrows(java.nio.charset.CharacterCodingException::class.java) { DriveChunkCodec.decode(byteArrayOf(0xC3.toByte(), 0x28)) }
    }

    @Test fun liveCheckpointsAndTheirOldOperationsAreNeverPublished() {
        val checkpoint = ReadingSession(id = "running-session", bookId = book.id, deviceId = "device-1",
            startedAt = 10, endedAt = 110, activeMillis = 100, finalized = false)
        val operation = SyncOperation(operationId = "old-checkpoint-operation", deviceId = "device-1", entity = SyncEntity.SESSION,
            entityId = checkpoint.id, value = Json.encodeToString(checkpoint))
        val raw = Snapshot(books = listOf(book), sessions = listOf(checkpoint))
        assertTrue(DriveChunkCodec.journal(raw, false).none { it.entity == SyncEntity.SESSION })
        val withHistory = raw.copy(operations = listOf(operation), conflicts = listOf(SyncConflict(SyncEntity.SESSION, checkpoint.id, "record", listOf(operation))))
        assertTrue(DriveChunkCodec.journal(withHistory, false).none { it.entity == SyncEntity.SESSION })
        assertFalse(DriveChunkCodec.eligibleOperation(operation, true))
        assertThrows(IllegalArgumentException::class.java) { DriveChunkCodec.encode(listOf(operation)) }
    }

    @Test fun finishedSessionIsSeededOnceAndCheckpointIdentityDoesNotSuppressIt() {
        val checkpoint = ReadingSession(id = "session-finished", bookId = book.id, deviceId = "device-1",
            startedAt = 10, endedAt = 110, activeMillis = 100, finalized = false)
        val checkpointOp = SyncOperation(operationId = "checkpoint-op", deviceId = "device-1", entity = SyncEntity.SESSION,
            entityId = checkpoint.id, value = Json.encodeToString(checkpoint))
        val finished = checkpoint.copy(endedAt = 210, activeMillis = 200, finalized = true)
        val snapshot = Snapshot(books = listOf(book), sessions = listOf(finished), operations = listOf(checkpointOp))
        val journal = DriveChunkCodec.journal(snapshot, false)
        val sessions = journal.filter { it.entity == SyncEntity.SESSION }
        assertEquals(1, sessions.size)
        assertEquals(finished, Json.decodeFromString<ReadingSession>(sessions.single().value))
        val restored = SyncReducer.apply(Snapshot(), journal)
        assertEquals(listOf(finished), restored.sessions)
        assertEquals(restored, SyncReducer.apply(restored, journal))
        assertEquals(journal, DriveChunkCodec.journal(snapshot, false))
    }

    @Test fun causalRestoredRecordsRemainPendingAfterOldOperationsWereUploaded() {
        val oldBook = book.copy(updatedAt = 10)
        val newBook = book.copy(title = "כותרת ששוחזרה", shelves = listOf("מדף משוחזר"), updatedAt = 20)
        val oldPosition = ReadingPosition(bookId = book.id, deviceId = "device-1", progression = 0.7, locator = "old", updatedAt = 10)
        val newPosition = oldPosition.copy(progression = 0.2, locator = "restored", updatedAt = 20)
        fun recordOp(id: String, entity: SyncEntity, entityId: String, value: String, parent: String? = null) = SyncOperation(
            operationId = id, deviceId = "device-1", entity = entity, entityId = entityId, value = value,
            timestamp = if (parent == null) 10 else 20, baseVersion = if (parent == null) 0 else 1,
            version = if (parent == null) 1 else 2, baseOperationId = parent)
        val oldBookOp = recordOp("old-book", SyncEntity.BOOK, book.id, Json.encodeToString(oldBook))
        val oldPositionOp = recordOp("old-position", SyncEntity.POSITION, "${book.id}:device-1", Json.encodeToString(oldPosition))
        val restoredBookOp = recordOp("restore-book", SyncEntity.BOOK, book.id, Json.encodeToString(newBook), oldBookOp.operationId)
        val restoredPositionOp = recordOp("restore-position", SyncEntity.POSITION, "${book.id}:device-1", Json.encodeToString(newPosition), oldPositionOp.operationId)
        val restored = Snapshot(books = listOf(newBook), positions = listOf(newPosition),
            operations = listOf(oldBookOp, oldPositionOp, restoredBookOp, restoredPositionOp))
        val journal = DriveChunkCodec.journal(restored, false)
        val receipts = setOf(oldBookOp.operationId, oldPositionOp.operationId)
        val pending = journal.filter { it.operationId !in receipts }
        assertEquals(setOf(restoredBookOp.operationId, restoredPositionOp.operationId), pending.map { it.operationId }.toSet())
        val downloaded = DriveChunkCodec.split(journal).flatMap { DriveChunkCodec.decode(it).operations }
        val otherDevice = SyncReducer.apply(Snapshot(), downloaded)
        assertEquals(listOf(newBook), otherDevice.books)
        assertEquals(listOf(newPosition), otherDevice.positions)
        assertEquals(otherDevice, SyncReducer.apply(otherDevice, downloaded))
    }
}
