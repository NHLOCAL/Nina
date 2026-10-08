package org.nina.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SyncReducerTest {
    private val book = Book(title = "Book")
    private val note = Annotation(bookId = book.id, note = "Initial")
    private val initial = Snapshot(books = listOf(book), annotations = listOf(note))
    private fun op(device: String, text: String, deleted: Boolean = false, parent: String? = null, version: Long = 2) = SyncOperation(
        deviceId = device, entity = SyncEntity.ANNOTATION, entityId = note.id, value = Json.encodeToString(note.copy(note = text, deleted = deleted, version = version)),
        baseVersion = version - 1, version = version, timestamp = version * 10, deleted = deleted, baseOperationId = parent,
    )

    @Test fun `reimporting operations is idempotent`() {
        val op = op("A", "A")
        val once = SyncReducer.apply(initial, listOf(op))
        assertEquals(once, SyncReducer.apply(once, listOf(op, op)))
        assertEquals("A", once.annotations.single().note)
    }

    @Test fun `concurrent edits preserve both branches and commute`() {
        val a = op("A", "A")
        val b = op("B", "B")
        val merged = SyncReducer.apply(initial, listOf(a, b))
        assertEquals(setOf(a.operationId, b.operationId), merged.conflicts.single().versions.map { it.operationId }.toSet())
        assertEquals(merged, SyncReducer.apply(initial, listOf(b, a)))
    }

    @Test fun `causal edit supersedes its parent but retains other concurrent branch`() {
        val a = op("A", "A")
        val b = op("B", "B")
        val next = op("A", "A2", parent = a.operationId, version = 3)
        val merged = SyncReducer.apply(initial, listOf(next, b, a))
        assertEquals(setOf(next.operationId, b.operationId), merged.conflicts.single().versions.map { it.operationId }.toSet())
    }

    @Test fun `concurrent deletion remains visible in conflicts and stale data does not resurrect tombstone`() {
        val deletion = op("A", "", deleted = true)
        val edit = op("B", "Still here")
        val merged = SyncReducer.apply(initial, listOf(deletion, edit))
        assertTrue(merged.conflicts.single().versions.any { it.deleted })
        val deleted = SyncReducer.apply(initial, listOf(deletion))
        val restored = SyncReducer.merge(deleted, initial, includeAnnotations = true)
        assertTrue(restored.annotations.single().deleted)
    }

    @Test fun `sessions deduplicate by stable id and backward reading position is respected`() {
        val session = ReadingSession(bookId = book.id, deviceId = "A", activeMillis = 50)
        val old = ReadingPosition(book.id, "A", "old", .8, 1)
        val recent = old.copy(locator = "new", progression = .2, updatedAt = 2)
        val merged = SyncReducer.merge(Snapshot(books = listOf(book), sessions = listOf(session), positions = listOf(old)), Snapshot(books = listOf(book), sessions = listOf(session), positions = listOf(recent)))
        assertEquals(1, merged.sessions.size)
        assertEquals(.2, merged.positions.single().progression, .0001)
    }

    @Test fun `disabled annotation sync preserves local notes and drops incoming note operations`() {
        val merged = SyncReducer.merge(initial, initial.copy(annotations = listOf(note.copy(note = "Remote")), operations = listOf(op("B", "Remote"))))
        assertEquals(listOf(note), merged.annotations)
        assertTrue(merged.operations.isEmpty())
    }

    @Test fun `operation identity reuse with changed contents is rejected`() {
        val op = op("A", "A")
        assertThrows(IllegalArgumentException::class.java) { SyncReducer.apply(initial, listOf(op, op.copy(value = "{}"))) }
    }

    @Test fun `explicit resolution supersedes every conflicting branch`() {
        val a = op("A", "A")
        val b = op("B", "B")
        val conflicted = SyncReducer.apply(initial, listOf(a, b))
        val resolution = op("C", "Chosen", version = 3).copy(parentOperationIds = listOf(a.operationId, b.operationId))
        val resolved = SyncReducer.apply(conflicted, listOf(resolution))
        assertTrue(resolved.conflicts.isEmpty())
        assertEquals("Chosen", resolved.annotations.single().note)
        assertEquals(resolved, SyncReducer.apply(resolved, listOf(a, b)))
    }

    @Test fun `book tombstone retains file sources sessions and metadata anchors`() {
        val source = FileSource(bookId = book.id, uri = "content://books/1")
        val session = ReadingSession(bookId = book.id, deviceId = "A")
        val deletion = SyncOperation(deviceId = "A", entity = SyncEntity.BOOK, entityId = book.id, deleted = true, value = Json.encodeToString(book))
        val removed = SyncReducer.apply(initial.copy(sources = listOf(source), sessions = listOf(session)), listOf(deletion))
        assertTrue(removed.books.single().hidden)
        assertEquals(listOf(source), removed.sources)
        assertEquals(listOf(session), removed.sessions)
    }

    @Test fun `same backup merged repeatedly deduplicates sources and positions`() {
        val source = FileSource(bookId = book.id, uri = "content://books/1")
        val position = ReadingPosition(book.id, "A", "location", .4, 1)
        val backup = initial.copy(sources = listOf(source), positions = listOf(position))
        val merged = SyncReducer.merge(backup, backup, includeAnnotations = true)
        assertEquals(1, merged.sources.size)
        assertEquals(1, merged.positions.size)
        assertEquals(merged, SyncReducer.merge(merged, backup, includeAnnotations = true))
    }

    @Test fun `older local journal does not overwrite newer unjournaled backup metadata or position`() {
        val old = book.copy(title = "Old", updatedAt = 1)
        val oldPosition = ReadingPosition(book.id, "A", "old", .8, 1)
        val operations = listOf(
            SyncOperation(deviceId = "A", entity = SyncEntity.BOOK, entityId = book.id, timestamp = 1, value = Json.encodeToString(old)),
            SyncOperation(deviceId = "A", entity = SyncEntity.POSITION, entityId = "${book.id}:A", timestamp = 1, value = Json.encodeToString(oldPosition)),
        )
        val incomingBook = old.copy(title = "Edited", metadataEdited = true, updatedAt = 2)
        val incomingPosition = oldPosition.copy(locator = "backward", progression = .1, updatedAt = 2)
        val merged = SyncReducer.merge(Snapshot(books = listOf(old), positions = listOf(oldPosition), operations = operations), Snapshot(books = listOf(incomingBook), positions = listOf(incomingPosition)))
        assertEquals("Edited", merged.books.single().title)
        assertEquals("backward", merged.positions.single().locator)
    }

    @Test fun `independent field operations preserve both changes`() {
        val a = SyncOperation(deviceId = "A", entity = SyncEntity.BOOK, entityId = book.id, field = "title", value = "\"New title\"")
        val b = SyncOperation(deviceId = "B", entity = SyncEntity.BOOK, entityId = book.id, field = "author", value = "\"New author\"")
        val merged = SyncReducer.apply(initial, listOf(a, b))
        assertEquals("New title", merged.books.single().title)
        assertEquals("New author", merged.books.single().author)
        assertTrue(merged.conflicts.isEmpty())
    }

    @Test fun `causal edits remain authoritative after wall clock rollback`() {
        val firstBook = book.copy(title = "First", updatedAt = 100)
        val firstPosition = ReadingPosition(book.id, "A", "first", .8, 100)
        val first = SyncOperation(deviceId = "A", entity = SyncEntity.BOOK, entityId = book.id, timestamp = 100, value = Json.encodeToString(firstBook))
        val position = SyncOperation(deviceId = "A", entity = SyncEntity.POSITION, entityId = "${book.id}:A", timestamp = 100, value = Json.encodeToString(firstPosition))
        val current = SyncReducer.apply(Snapshot(books = listOf(book)), listOf(first, position))
        val next = first.copy(operationId = Book().id, timestamp = 10, version = 2, baseVersion = 1,
            baseOperationId = first.operationId, value = Json.encodeToString(firstBook.copy(title = "Second", updatedAt = 10)))
        val nextPosition = position.copy(operationId = Book().id, timestamp = 10, version = 2, baseVersion = 1,
            baseOperationId = position.operationId, value = Json.encodeToString(firstPosition.copy(locator = "backward", progression = .1, updatedAt = 10)))
        val changed = SyncReducer.apply(current, listOf(next, nextPosition))
        assertEquals("Second", changed.books.single().title)
        assertEquals("backward", changed.positions.single().locator)
        assertTrue(changed.conflicts.isEmpty())
        assertEquals(changed, SyncReducer.apply(changed, listOf(first, position)))
    }
}
