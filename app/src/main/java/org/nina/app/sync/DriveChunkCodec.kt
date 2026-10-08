package org.nina.app.sync

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.nina.core.*
import org.nina.core.Annotation

/** Portable operation envelope. No sources, settings, SQLite data or book bytes enter this format. */
object DriveChunkCodec {
    const val MAX_BYTES = 1024 * 1024
    const val MAX_OPERATIONS = 256
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }

    @Serializable
    data class Chunk(val format: String = "nina-operations", val schemaVersion: Int = 1,
        val chunkId: String, val sha256: String, val operations: List<SyncOperation>)

    fun encode(operations: List<SyncOperation>): ByteArray {
        require(operations.all { eligibleOperation(it, includeAnnotations = true) }) { "Unfinished reading sessions must remain local" }
        val canonical = canonical(operations)
        val hash = hash(canonical)
        return json.encodeToString(Chunk(chunkId = hash, sha256 = hash, operations = operations.sortedBy { it.operationId }))
            .toByteArray(Charsets.UTF_8).also { require(it.size <= MAX_BYTES) { "Sync chunk exceeds the size limit" } }
    }

    fun decode(bytes: ByteArray): Chunk {
        require(bytes.size <= MAX_BYTES) { "Sync chunk exceeds the size limit" }
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        val chunk = json.decodeFromString<Chunk>(text)
        require(chunk.format == "nina-operations" && chunk.schemaVersion == 1) { "Unsupported Drive sync schema" }
        val hash = hash(canonical(chunk.operations))
        require(chunk.sha256 == hash && chunk.chunkId == hash) { "Drive sync checksum mismatch" }
        return chunk
    }

    /** Smaller splits accommodate large individual notes without allowing unbounded downloads. */
    fun split(operations: List<SyncOperation>): List<ByteArray> {
        fun bounded(items: List<SyncOperation>): List<ByteArray> = try { listOf(encode(items)) }
        catch (error: IllegalArgumentException) {
            if (items.size <= 1) throw error
            bounded(items.take(items.size / 2)) + bounded(items.drop(items.size / 2))
        }
        return operations.sortedBy { it.operationId }.chunked(MAX_OPERATIONS).flatMap(::bounded)
    }

    /** Backups can contain records predating the journal. Seed only identities without a record operation. */
    fun journal(snapshot: Snapshot, includeAnnotations: Boolean): List<SyncOperation> {
        val byId = linkedMapOf<String, SyncOperation>()
        (snapshot.operations + snapshot.conflicts.flatMap { it.versions })
            .filter { eligibleOperation(it, includeAnnotations) }.forEach { operation ->
                val previous = byId.putIfAbsent(operation.operationId, operation)
                require(previous == null || previous == operation) { "Operation identity was reused with different content" }
            }
        val operations = byId.values.toMutableList()
        val represented = operations.filter { it.field == "record" }.map { it.entity to it.entityId }.toMutableSet()
        fun seed(entity: SyncEntity, id: String, value: String, time: Long, deleted: Boolean = false) {
            if (!represented.add(entity to id)) return
            operations += SyncOperation(operationId = UUID.nameUUIDFromBytes("seed:$entity:$id:$value".toByteArray(Charsets.UTF_8)).toString(),
                deviceId = "backup-seed", entity = entity, entityId = id, value = value, timestamp = time.coerceAtLeast(0), deleted = deleted)
        }
        snapshot.books.forEach { seed(SyncEntity.BOOK, it.id, json.encodeToString(it), it.updatedAt, it.hidden) }
        snapshot.positions.forEach { seed(SyncEntity.POSITION, "${it.bookId}:${it.deviceId}", json.encodeToString(it), it.updatedAt) }
        snapshot.sessions.filter { it.finalized && it.activeMillis > 0 }.forEach { seed(SyncEntity.SESSION, it.id, json.encodeToString(it), it.endedAt) }
        if (includeAnnotations) snapshot.annotations.forEach { seed(SyncEntity.ANNOTATION, it.id, json.encodeToString(it), it.updatedAt, it.deleted) }
        require(operations.size <= 100_000) { "Sync journal exceeds the operation limit" }
        return operations
    }

    /** Also applies to old drafts and imported cloud records, so checkpoints cannot bypass journal filtering. */
    fun eligibleOperation(operation: SyncOperation, includeAnnotations: Boolean): Boolean {
        if (!includeAnnotations && operation.entity == SyncEntity.ANNOTATION) return false
        if (operation.entity == SyncEntity.SESSION && operation.field == "record" && operation.value.isNotBlank()) {
            return json.decodeFromString<ReadingSession>(operation.value).finalized
        }
        return true
    }

    private fun canonical(operations: List<SyncOperation>): ByteArray {
        require(operations.isNotEmpty() && operations.size <= MAX_OPERATIONS) { "Invalid sync operation count" }
        require(operations.map { it.operationId }.distinct().size == operations.size) { "Duplicate operation identity" }
        operations.forEach { op ->
            require(listOf(op.operationId, op.deviceId, op.entityId).all { it.isNotBlank() && it.length <= 512 }) { "Invalid operation identity" }
            require(op.baseVersion >= 0 && op.version > op.baseVersion && op.timestamp >= 0) { "Invalid operation version" }
            require(op.field.matches(Regex("[A-Za-z][A-Za-z0-9]*")) && op.value.length <= MAX_BYTES && op.parentOperationIds.size <= 1000) { "Invalid operation payload" }
            if (op.value.isBlank()) require(op.deleted) { "Missing operation payload" }
            else {
                json.parseToJsonElement(op.value)
                if (op.field == "record") when (op.entity) {
                    SyncEntity.BOOK -> require(json.decodeFromString<Book>(op.value).id == op.entityId)
                    SyncEntity.POSITION -> json.decodeFromString<ReadingPosition>(op.value).let {
                        require("${it.bookId}:${it.deviceId}" == op.entityId && it.progression.isFinite() && it.progression in 0.0..1.0)
                    }
                    SyncEntity.SESSION -> json.decodeFromString<ReadingSession>(op.value).let {
                        require(it.id == op.entityId && it.activeMillis >= 0 && it.endedAt >= it.startedAt)
                    }
                    SyncEntity.ANNOTATION -> require(json.decodeFromString<Annotation>(op.value).id == op.entityId)
                }
            }
        }
        return json.encodeToString(operations.sortedBy { it.operationId }).toByteArray(Charsets.UTF_8)
    }

    private fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
