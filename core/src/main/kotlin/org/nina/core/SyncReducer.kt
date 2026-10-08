package org.nina.core

import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

object SyncReducer {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }

    fun merge(local: Snapshot, incoming: Snapshot, includeAnnotations: Boolean = local.settings.syncAnnotations): Snapshot {
        require(local.schemaVersion == 1 && incoming.schemaVersion == 1) { "Unsupported sync schema" }
        val annotationConflicts = if (includeAnnotations) {
            val remote = incoming.annotations.associateBy { it.id }
            local.annotations.mapNotNull { item ->
                val other = remote[item.id] ?: return@mapNotNull null
                if (item != other && item.version == other.version) {
                    SyncConflict(SyncEntity.ANNOTATION, item.id, "record", listOf(synthetic(item), synthetic(other)))
                } else null
            }
        } else emptyList()
        val combined = local.copy(
            books = combine(local.books, incoming.books, { it.id }, { it.metadataEdited }, { it.updatedAt }, { json.encodeToString(it) }),
            sources = combine(local.sources, incoming.sources, { it.id }, { false }, { it.modifiedAt }, { json.encodeToString(it) }),
            positions = combine(local.positions, incoming.positions, { "${it.bookId}:${it.deviceId}" }, { false }, { it.updatedAt }, { json.encodeToString(it) }),
            sessions = combine(local.sessions, incoming.sessions, { it.id }, { false }, { it.endedAt }, { json.encodeToString(it) }),
            annotations = if (includeAnnotations) combine(local.annotations, incoming.annotations, { it.id }, { false }, { it.version }, { json.encodeToString(it) }) else local.annotations,
            conflicts = local.conflicts + incoming.conflicts.filter { includeAnnotations || it.entity != SyncEntity.ANNOTATION } + annotationConflicts,
        )
        return apply(combined, incoming.operations, includeAnnotations)
    }

    /** Replays immutable operations in a deterministic order, including local operations already persisted by the journal. */
    fun apply(snapshot: Snapshot, operations: List<SyncOperation>, includeAnnotations: Boolean = true): Snapshot {
        require(snapshot.schemaVersion == 1) { "Unsupported sync schema" }
        val all = snapshot.operations + snapshot.conflicts.flatMap { it.versions } +
            operations.filter { includeAnnotations || it.entity != SyncEntity.ANNOTATION }
        require(all.size <= 200_000) { "Too many sync operations" }
        val byId = linkedMapOf<String, SyncOperation>()
        all.forEach { operation ->
            validate(operation)
            val previous = byId.putIfAbsent(operation.operationId, operation)
            require(previous == null || previous == operation) { "Operation identity was reused with different content" }
        }
        val books = snapshot.books.associateBy { it.id }.toMutableMap()
        val positions = snapshot.positions.associateBy { "${it.bookId}:${it.deviceId}" }.toMutableMap()
        val sessions = snapshot.sessions.associateBy { it.id }.toMutableMap()
        val annotations = snapshot.annotations.associateBy { it.id }.toMutableMap()
        val conflicts = mutableListOf<SyncConflict>()
        val groups = byId.values.groupBy { Triple(it.entity, it.entityId, it.field) }.entries.sortedWith(
            compareBy({ it.key.first.ordinal }, { it.key.second }, { if (it.key.third == "record") "" else it.key.third }))
        for ((key, group) in groups) {
            if (!includeAnnotations && key.first == SyncEntity.ANNOTATION) {
                snapshot.conflicts.filterTo(conflicts) { it.entity == key.first && it.entityId == key.second && it.field == key.third }
                continue
            }
            val heads = heads(group).sortedBy { it.operationId }
            if (heads.size > 1) conflicts += SyncConflict(key.first, key.second, key.third, heads)
            val selected = heads.maxWithOrNull(compareBy<SyncOperation>({ it.timestamp }, { it.version }, { it.deleted }, { it.operationId })) ?: continue
            when (selected.entity) {
                SyncEntity.BOOK -> {
                    val old = books[selected.entityId]
                    val updated = materialize<Book>(selected, old)
                    if (updated != null) {
                        require(updated.id == selected.entityId) { "Book operation changes identity" }
                        if (!selected.deleted && selected.field == "record" && old != null &&
                            ((old.metadataEdited && !updated.metadataEdited && selected.parentOperationIds.isEmpty()) ||
                                (old.updatedAt > selected.timestamp && old.updatedAt > updated.updatedAt &&
                                    !represented(old, group, setOf("updatedAt", "hidden"))))) continue
                        books[updated.id] = updated.copy(hidden = if (selected.deleted) true else updated.hidden,
                            updatedAt = maxOf(updated.updatedAt, selected.timestamp, old?.updatedAt ?: 0))
                    }
                }
                SyncEntity.POSITION -> {
                    if (selected.deleted) positions.remove(selected.entityId)
                    else {
                        val updated = materialize<ReadingPosition>(selected, positions[selected.entityId]) ?: continue
                        require("${updated.bookId}:${updated.deviceId}" == selected.entityId) { "Position operation changes identity" }
                        require(updated.progression.isFinite() && updated.progression in 0.0..1.0)
                        val old = positions[selected.entityId]
                        if (old != null && old.updatedAt > updated.updatedAt && old.updatedAt > selected.timestamp &&
                            !represented(old, group, setOf("updatedAt"))) continue
                        positions[selected.entityId] = updated.copy(updatedAt = maxOf(updated.updatedAt, selected.timestamp, old?.updatedAt ?: 0))
                    }
                }
                SyncEntity.SESSION -> {
                    if (selected.deleted) sessions.remove(selected.entityId)
                    else {
                        val updated = materialize<ReadingSession>(selected, sessions[selected.entityId]) ?: continue
                        require(updated.id == selected.entityId && updated.activeMillis >= 0 && updated.endedAt >= updated.startedAt) { "Invalid session operation" }
                        val old = sessions[selected.entityId]
                        if (old != null && old.endedAt > updated.endedAt && old.endedAt > selected.timestamp &&
                            !represented(old, group, emptySet())) continue
                        sessions[updated.id] = updated
                    }
                }
                SyncEntity.ANNOTATION -> {
                    val updated = materialize<Annotation>(selected, annotations[selected.entityId]) ?: continue
                    require(updated.id == selected.entityId) { "Annotation operation changes identity" }
                    val old = annotations[selected.entityId]
                    if (!selected.deleted && old != null && old.version > maxOf(updated.version, selected.version)) continue
                    annotations[updated.id] = updated.copy(deleted = selected.deleted || updated.deleted,
                        version = maxOf(updated.version, selected.version), updatedAt = maxOf(updated.updatedAt, selected.timestamp))
                }
            }
        }
        return snapshot.copy(books = books.values.sortedBy { it.id }, sources = snapshot.sources.distinctBy { it.id }.sortedBy { it.id },
            positions = positions.values.sortedWith(compareBy({ it.bookId }, { it.deviceId })), sessions = sessions.values.sortedBy { it.id },
            annotations = if (includeAnnotations) annotations.values.sortedBy { it.id } else snapshot.annotations,
            operations = byId.values.sortedBy { it.operationId },
            conflicts = conflicts.distinctBy { Triple(it.entity, it.entityId, it.field) }.sortedWith(compareBy({ it.entity.ordinal }, { it.entityId }, { it.field })))
    }

    private fun heads(operations: List<SyncOperation>): List<SyncOperation> {
        val byId = operations.associateBy { it.operationId }
        val parents = operations.associate { operation ->
            val explicit = (operation.parentOperationIds + listOfNotNull(operation.baseOperationId)).distinct()
            val inferred = if (explicit.isEmpty() && operation.baseVersion > 0) {
                val candidates = operations.filter { it.operationId != operation.operationId && it.version == operation.baseVersion }
                if (candidates.size == 1) candidates.map { it.operationId }
                else candidates.filter { it.deviceId == operation.deviceId }.map { it.operationId }
            } else emptyList()
            val known = (explicit + inferred).filter { it in byId }.toSet()
            require(operation.operationId !in known) { "Sync operation refers to itself" }
            known.forEach { require(byId.getValue(it).version < operation.version) { "Invalid causal operation version" } }
            operation.operationId to known
        }
        // Strictly increasing parent versions rule out cycles without recursion or unbounded graph walks.
        val superseded = parents.values.flatten().toSet()
        return operations.filter { it.operationId !in superseded }
    }

    private inline fun <reified T> materialize(operation: SyncOperation, previous: T?): T? {
        if (operation.value.isBlank()) {
            require(operation.deleted) { "Sync operation has no payload" }
            return previous
        }
        val payload = json.parseToJsonElement(operation.value)
        if (operation.field == "record") return json.decodeFromJsonElement<T>(payload)
        require(operation.field !in setOf("id", "bookId", "deviceId")) { "Identity fields cannot be changed" }
        require(previous != null) { "Field update has no base record" }
        val fields = json.encodeToJsonElement(previous).jsonObject.toMutableMap()
        require(operation.field in fields) { "Unknown sync field" }
        fields[operation.field] = payload
        return json.decodeFromJsonElement<T>(JsonObject(fields))
    }

    /** Protect an imported, unjournaled record while letting known causal children override clock skew. */
    private inline fun <reified T> represented(record: T, operations: List<SyncOperation>, ignored: Set<String>): Boolean {
        val expected = json.encodeToJsonElement(record).jsonObject.filterKeys { it !in ignored }
        return operations.any { operation ->
            operation.field == "record" && operation.value.isNotBlank() &&
                json.encodeToJsonElement(json.decodeFromString<T>(operation.value)).jsonObject.filterKeys { it !in ignored } == expected
        }
    }

    private fun validate(operation: SyncOperation) {
        require(operation.operationId.isNotBlank() && operation.deviceId.isNotBlank() && operation.entityId.isNotBlank()) { "Sync operation is missing identity" }
        require(operation.version > operation.baseVersion && operation.baseVersion >= 0 && operation.timestamp >= 0) { "Invalid sync version" }
        require(operation.field.matches(Regex("[A-Za-z][A-Za-z0-9]*")) && operation.value.length <= 1_048_576 && operation.parentOperationIds.size <= 1_000) { "Invalid sync payload" }
        if (operation.value.isNotBlank()) json.parseToJsonElement(operation.value)
    }

    private fun synthetic(annotation: Annotation): SyncOperation {
        val payload = json.encodeToString(annotation)
        return SyncOperation(operationId = UUID.nameUUIDFromBytes(("annotation:$payload").toByteArray()).toString(), deviceId = "backup",
            entity = SyncEntity.ANNOTATION, entityId = annotation.id, value = payload, version = annotation.version,
            timestamp = annotation.updatedAt, deleted = annotation.deleted)
    }

    private fun <T> combine(first: List<T>, second: List<T>, id: (T) -> String, priority: (T) -> Boolean,
        version: (T) -> Long, payload: (T) -> String): List<T> = (first + second).groupBy(id).toSortedMap().values.map { candidates ->
        candidates.maxWith(compareBy(priority, version, payload))
    }
}
