package org.nina.core

import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable enum class BookFormat { EPUB, PDF, TXT, DOCX }
@Serializable enum class ReadingStatus { NOT_STARTED, READING, FINISHED }
@Serializable enum class AnnotationType { BOOKMARK, HIGHLIGHT, NOTE }

@Serializable
data class Book(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val author: String = "",
    val format: BookFormat = BookFormat.EPUB,
    val language: String = "he",
    val description: String = "",
    val series: String = "",
    val volume: String = "",
    val year: Int? = null,
    val tags: List<String> = emptyList(),
    val shelves: List<String> = emptyList(),
    val status: ReadingStatus = ReadingStatus.NOT_STARTED,
    val metadataEdited: Boolean = false,
    val updatedAt: Long = 0,
    val contentVersion: String = "",
    val turnRightAdvances: Boolean? = null,
    val direction: String = "auto",
    val hidden: Boolean = false,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
)

@Serializable
data class FileSource(
    val id: String = UUID.randomUUID().toString(),
    val bookId: String = "",
    val uri: String = "",
    val sha256: String = "",
    val size: Long = 0,
    val modifiedAt: Long = 0,
    val available: Boolean = true,
)

@Serializable
data class ReadingPosition(
    val bookId: String = "",
    val deviceId: String = "",
    val locator: String = "",
    val progression: Double = 0.0,
    val updatedAt: Long = 0,
)

@Serializable
data class ReadingSession(
    val id: String = UUID.randomUUID().toString(),
    val bookId: String = "",
    val deviceId: String = "",
    val startedAt: Long = 0,
    val endedAt: Long = 0,
    val activeMillis: Long = 0,
    val startProgress: Double = 0.0,
    val endProgress: Double = 0.0,
    val finalized: Boolean = true,
)

@Serializable
data class Annotation(
    val id: String = UUID.randomUUID().toString(),
    val bookId: String = "",
    val type: AnnotationType = AnnotationType.NOTE,
    val quote: String = "",
    val note: String = "",
    val locator: String = "",
    val contentVersion: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val version: Long = 1,
    val deleted: Boolean = false,
)

@Serializable
data class ReaderSettings(
    val fontSizeSp: Float = 22f,
    val lineHeight: Float = 1.6f,
    val marginsDp: Int = 20,
    val inactivityTimeoutMillis: Long = 600_000,
    val refreshEveryPages: Int = 0,
    val turnRightAdvances: Boolean = false,
    val syncAnnotations: Boolean = false,
    val fontFamily: String = "serif",
    val fontWeight: Int = 400,
    val alignment: String = "start",
    val continuousScroll: Boolean = false,
    // PDF image contrast is independent of text font weight.
    val contrast: Float = 1f,
)

@Serializable enum class SyncEntity { BOOK, POSITION, SESSION, ANNOTATION }

/** The value is JSON for a whole record or a single named field. Parent identity provides causality. */
@Serializable
data class SyncOperation(
    val operationId: String = UUID.randomUUID().toString(),
    val deviceId: String = "",
    val entity: SyncEntity = SyncEntity.BOOK,
    val entityId: String = "",
    val field: String = "record",
    val value: String = "",
    val baseVersion: Long = 0,
    val version: Long = 1,
    val timestamp: Long = 0,
    val deleted: Boolean = false,
    val baseOperationId: String? = null,
    val parentOperationIds: List<String> = emptyList(),
)

@Serializable
data class SyncConflict(
    val entity: SyncEntity,
    val entityId: String,
    val field: String,
    val versions: List<SyncOperation> = emptyList(),
)

@Serializable
data class Snapshot(
    val books: List<Book> = emptyList(),
    val sources: List<FileSource> = emptyList(),
    val positions: List<ReadingPosition> = emptyList(),
    val sessions: List<ReadingSession> = emptyList(),
    val annotations: List<Annotation> = emptyList(),
    val settings: ReaderSettings = ReaderSettings(),
    val schemaVersion: Int = 1,
    val operations: List<SyncOperation> = emptyList(),
    val conflicts: List<SyncConflict> = emptyList(),
    val settingsIncluded: Boolean = true,
)
