package org.nina.app.data

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.nina.core.*
import org.nina.core.Annotation

class NinaRepository(private val context: Context, databaseName: String = "nina.db") {
    private val database = Room.databaseBuilder(context, NinaDatabase::class.java, databaseName).build()
    private val dao = database.dao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preferences = context.getSharedPreferences("nina-device", Context.MODE_PRIVATE)
    val deviceId: String = preferences.getString("deviceId", null) ?: UUID.randomUUID().toString().also { preferences.edit().putString("deviceId", it).commit() }
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }
    /** Null until the first database read finishes, so screens can tell "still loading" from "empty". */
    val loadedState: StateFlow<Snapshot?> = dao.observeRecords().map<List<StoredRecord>, Snapshot?> { decode(it) }.stateIn(scope, SharingStarted.Eagerly, null)
    val state: StateFlow<Snapshot> = loadedState.map { it ?: Snapshot() }.stateIn(scope, SharingStarted.Eagerly, Snapshot())
    val settings: StateFlow<ReaderSettings> = state.map { it.settings }.stateIn(scope, SharingStarted.Eagerly, ReaderSettings())

    suspend fun snapshot(): Snapshot = withContext(Dispatchers.IO) { decode(dao.records()) }
    suspend fun book(id: String): Book? = withContext(Dispatchers.IO) { dao.record("book", id)?.let { json.decodeFromString<Book>(it.payload) } }
    suspend fun sources(bookId: String): List<FileSource> = withContext(Dispatchers.IO) { dao.recordsForKind("source").map { json.decodeFromString<FileSource>(it.payload) }.filter { it.bookId == bookId } }
    suspend fun position(bookId: String): ReadingPosition? = withContext(Dispatchers.IO) {
        dao.record("position", "$bookId:$deviceId")?.let { json.decodeFromString<ReadingPosition>(it.payload) }
            ?: dao.recordsForKind("position").map { json.decodeFromString<ReadingPosition>(it.payload) }.filter { it.bookId == bookId }.maxByOrNull { it.updatedAt }
    }
    suspend fun searchBooks(query: String): Set<String> {
        val tokens = Regex("[\\p{L}\\p{N}]+").findAll(HebrewNormalizer.normalize(query)).map { "\"${it.value}\"*" }.toList()
        return if (tokens.isEmpty()) emptySet() else dao.search(tokens.joinToString(" ")).toSet()
    }

    suspend fun updateBook(book: Book) = database.withTransaction {
        val updated = book.copy(updatedAt = System.currentTimeMillis())
        put("book", updated.id, updated)
        journal(SyncEntity.BOOK, updated.id, json.encodeToString(updated))
        indexBook(updated)
    }

    suspend fun addSource(source: FileSource) = put("source", source.id, source)
    suspend fun addImported(book: Book, source: FileSource) = database.withTransaction {
        put("book", book.id, book); put("source", source.id, source)
        indexBook(book); journal(SyncEntity.BOOK, book.id, json.encodeToString(book))
    }

    suspend fun savePosition(bookId: String, locator: String, progression: Double) = database.withTransaction {
        val record = ReadingPosition(bookId = bookId, deviceId = deviceId, locator = locator, progression = progression.coerceIn(0.0, 1.0), updatedAt = System.currentTimeMillis())
        put("position", "$bookId:$deviceId", record)
        journal(SyncEntity.POSITION, "$bookId:$deviceId", json.encodeToString(record))
        val current = book(bookId)
        if (current != null && current.status == ReadingStatus.NOT_STARTED) {
            val changed = current.copy(status = ReadingStatus.READING, startedAt = current.startedAt ?: record.updatedAt, updatedAt = record.updatedAt)
            put("book", current.id, changed); journal(SyncEntity.BOOK, current.id, json.encodeToString(changed))
        }
    }

    suspend fun saveSession(session: ReadingSession, finalized: Boolean = true) = database.withTransaction {
        val record = session.copy(finalized = finalized)
        put("session", record.id, record)
        // Checkpoints stay local. A finished session is journaled only when its duration is nonzero.
        if (finalized && record.activeMillis > 0) journal(SyncEntity.SESSION, record.id, json.encodeToString(record))
    }

    suspend fun addAnnotation(bookId: String, type: AnnotationType, quote: String, note: String, locator: String) {
        val now = System.currentTimeMillis()
        val item = Annotation(bookId = bookId, type = type, quote = quote, note = note, locator = locator, contentVersion = book(bookId)?.contentVersion ?: "", createdAt = now, updatedAt = now)
        updateAnnotation(item)
    }

    suspend fun updateAnnotation(item: Annotation) = database.withTransaction {
        val old = snapshot().annotations.find { it.id == item.id }
        val changed = item.copy(version = (old?.version ?: 0) + 1, updatedAt = System.currentTimeMillis())
        put("annotation", changed.id, changed)
        journal(SyncEntity.ANNOTATION, changed.id, json.encodeToString(changed), changed.deleted)
    }
    suspend fun updateSettings(settings: ReaderSettings) = put("settings", "reader", settings)

    suspend fun removeBook(bookId: String) = database.withTransaction {
        val current = book(bookId) ?: return@withTransaction
        journal(SyncEntity.BOOK, current.id, json.encodeToString(current), deleted = true)
        // Book tombstones are resolved by the same reducer as remote operations.
        val merged = SyncReducer.apply(snapshot(), snapshot().operations.filter { it.entity == SyncEntity.BOOK && it.entityId == bookId }.takeLast(1))
        replace(merged)
    }

    suspend fun importSnapshot(incoming: Snapshot, replaceAll: Boolean = false, beforeCommit: suspend () -> Unit = {}) = database.withTransaction {
        // Defensive validation also covers callers other than the document picker.
        SnapshotBackup.validateSnapshot(incoming)
        val current = snapshot()
        val effective = if (incoming.settingsIncluded) incoming else incoming.copy(settings = current.settings)
        val merged = if (replaceAll) effective else SyncReducer.merge(current, effective, includeAnnotations = true)
        replace(merged)
        // Restored raw records can be newer than their old journal. Publish those changes
        // as causal descendants instead of allowing a stale journal to hide them forever.
        val represented = merged.operations.map { Triple(it.entity, it.entityId, it.value) }.toSet()
        val heads = merged.operations.filter { it.field == "record" }.groupBy { it.entity to it.entityId }.mapValues { (_, list) -> list.maxWith(compareBy<SyncOperation> { it.version }.thenBy { it.timestamp }.thenBy { it.operationId }) }.toMutableMap()
        suspend fun restored(entity: SyncEntity, id: String, value: String, deleted: Boolean = false) {
            if (Triple(entity, id, value) !in represented) {
                val last = heads[entity to id]
                val operation = newOperation(entity, id, value, deleted, last)
                put("operation", operation.operationId, operation)
                put("operation-head", "$entity:$id", operation)
                heads[entity to id] = operation
            }
        }
        merged.books.forEach { restored(SyncEntity.BOOK, it.id, json.encodeToString(it), it.hidden) }
        merged.positions.forEach { restored(SyncEntity.POSITION, "${it.bookId}:${it.deviceId}", json.encodeToString(it)) }
        merged.sessions.filter { it.finalized && it.activeMillis > 0 }.forEach { restored(SyncEntity.SESSION, it.id, json.encodeToString(it)) }
        merged.annotations.forEach { restored(SyncEntity.ANNOTATION, it.id, json.encodeToString(it), it.deleted) }
        beforeCommit()
    }

    suspend fun applyOperations(operations: List<SyncOperation>) = database.withTransaction {
        val current = snapshot()
        replace(SyncReducer.apply(current, operations, includeAnnotations = current.settings.syncAnnotations))
    }

    fun close() {
        // A cancelled Room observer can still be finishing a query. Wait before closing its pool.
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        database.close()
    }

    suspend fun recoverInterruptedSessions() {
        snapshot().sessions.filter { !it.finalized }.forEach { session ->
            // Preserve only checkpointed time; never add wall time while the app was stopped.
            saveSession(session.copy(finalized = true), finalized = true)
        }
    }

    suspend fun resolveConflict(conflict: SyncConflict, selected: SyncOperation) = database.withTransaction {
        val current = snapshot()
        val newOperation = selected.copy(operationId = UUID.randomUUID().toString(), deviceId = deviceId,
            baseVersion = conflict.versions.maxOf { it.version }, version = conflict.versions.maxOf { it.version } + 1,
            baseOperationId = selected.operationId, parentOperationIds = conflict.versions.map { it.operationId }, timestamp = System.currentTimeMillis())
        val resolved = SyncReducer.apply(current.copy(conflicts = current.conflicts.filterNot { it.entity == conflict.entity && it.entityId == conflict.entityId && it.field == conflict.field }), listOf(newOperation), includeAnnotations = true)
        replace(resolved)
    }

    private suspend fun indexBook(book: Book) {
        val name = book.author.trim()
        val authorId = UUID.nameUUIDFromBytes(HebrewNormalizer.normalize(name).toByteArray()).toString()
        dao.author(AuthorRecord(authorId, name, HebrewNormalizer.normalize(name)))
        dao.clearBookAuthors(book.id); dao.bookAuthor(BookAuthorRecord(book.id, authorId))
        dao.clearBookIndex(book.id)
        dao.index(LibraryFts(book.id, HebrewNormalizer.normalize(listOf(book.title, book.author, book.series, book.tags.joinToString(" ")).joinToString(" "))))
    }

    private suspend fun journal(entity: SyncEntity, id: String, payload: String, deleted: Boolean = false) {
        val last = dao.record("operation-head", "$entity:$id")?.let { json.decodeFromString<SyncOperation>(it.payload) }
            ?: dao.recordsForKind("operation").map { json.decodeFromString<SyncOperation>(it.payload) }.filter { it.entity == entity && it.entityId == id && it.field == "record" }
                .maxWithOrNull(compareBy<SyncOperation> { it.version }.thenBy { it.timestamp }.thenBy { it.operationId })
        val operation = newOperation(entity, id, payload, deleted, last)
        put("operation", operation.operationId, operation)
        put("operation-head", "$entity:$id", operation)
    }

    private fun newOperation(entity: SyncEntity, id: String, payload: String, deleted: Boolean, last: SyncOperation?) =
        SyncOperation(operationId = UUID.randomUUID().toString(), deviceId = deviceId, entity = entity,
            entityId = id, value = payload, baseVersion = last?.version ?: 0, version = (last?.version ?: 0) + 1,
            timestamp = System.currentTimeMillis(), deleted = deleted, baseOperationId = last?.operationId)

    private suspend inline fun <reified T> put(kind: String, id: String, value: T) = dao.put(StoredRecord(kind, id, json.encodeToString(value)))

    private fun decode(rows: List<StoredRecord>): Snapshot {
        val grouped = rows.groupBy { it.kind }
        fun <T> items(kind: String, parse: (String) -> T): List<T> = grouped[kind].orEmpty().map { parse(it.payload) }
        return Snapshot(books = items("book") { json.decodeFromString<Book>(it) }, sources = items("source") { json.decodeFromString<FileSource>(it) },
            positions = items("position") { json.decodeFromString<ReadingPosition>(it) }, sessions = items("session") { json.decodeFromString<ReadingSession>(it) },
            annotations = items("annotation") { json.decodeFromString<Annotation>(it) }, settings = rows.find { it.kind == "settings" }?.let { json.decodeFromString<ReaderSettings>(it.payload) } ?: ReaderSettings(),
            operations = items("operation") { json.decodeFromString<SyncOperation>(it) }, conflicts = items("conflict") { json.decodeFromString<SyncConflict>(it) })
    }

    private suspend fun replace(snapshot: Snapshot) {
        dao.clear()
        dao.clearAllBookAuthors(); dao.clearAuthors(); dao.clearIndex()
        snapshot.books.forEach { put("book", it.id, it); indexBook(it) }
        snapshot.sources.forEach { put("source", it.id, it) }
        snapshot.positions.forEach { put("position", "${it.bookId}:${it.deviceId}", it) }
        snapshot.sessions.forEach { put("session", it.id, it) }
        snapshot.annotations.forEach { put("annotation", it.id, it) }
        snapshot.operations.forEach { put("operation", it.operationId, it) }
        snapshot.operations.filter { it.field == "record" }.groupBy { it.entity to it.entityId }.forEach { (key, operations) ->
            put("operation-head", "${key.first}:${key.second}", operations.maxWith(compareBy<SyncOperation> { it.version }.thenBy { it.timestamp }.thenBy { it.operationId }))
        }
        snapshot.conflicts.forEach { put("conflict", "${it.entity}:${it.entityId}:${it.field}", it) }
        put("settings", "reader", snapshot.settings)
    }
}
