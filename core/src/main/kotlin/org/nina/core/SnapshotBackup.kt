package org.nina.core

import java.io.InputStream
import java.io.OutputStream
import java.io.ByteArrayInputStream
import java.io.FilterOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class BackupException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

object SnapshotBackup {
    const val MAX_DATA_BYTES = 8 * 1024 * 1024
    const val MAX_ARCHIVE_BYTES = 16 * 1024 * 1024
    private const val MAX_MANIFEST_BYTES = 64 * 1024
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false; isLenient = false }

    @Serializable
    private data class Manifest(
        val format: String = "nina-backup",
        val schemaVersion: Int = 1,
        val dataFile: String = "data.json",
        val dataBytes: Int,
        val sha256: String,
        val books: Int,
        val sources: Int,
        val positions: Int,
        val sessions: Int,
        val annotations: Int,
    )

    fun write(snapshot: Snapshot, output: OutputStream) = guarded {
        validate(snapshot)
        val data = json.encodeToString(snapshot).toByteArray(Charsets.UTF_8)
        checkBackup(data.size <= MAX_DATA_BYTES, "Backup data exceeds the size limit")
        val manifest = Manifest(dataBytes = data.size, sha256 = hash(data), books = snapshot.books.size,
            sources = snapshot.sources.size, positions = snapshot.positions.size, sessions = snapshot.sessions.size,
            annotations = snapshot.annotations.size)
        val manifestBytes = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
        // Closing the ZIP releases native deflater resources but leaves the caller's SAF stream open.
        val borrowed = object : FilterOutputStream(output) { override fun close() { flush() } }
        ZipOutputStream(borrowed).use { zip ->
            for ((name, bytes) in listOf("manifest.json" to manifestBytes, "data.json" to data)) {
                zip.putNextEntry(ZipEntry(name).apply { time = 0 })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    /** The entire archive is validated in bounded memory before any record is returned for a DB transaction. */
    fun read(input: InputStream): Snapshot = guarded {
        val archive = limitedBytes(input, MAX_ARCHIVE_BYTES)
        validateDirectory(archive)
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(archive)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                checkBackup(!entry.isDirectory && entry.name in setOf("manifest.json", "data.json"), "Unexpected archive path")
                checkBackup(entry.name !in entries, "Duplicate archive entry")
                checkBackup(entry.method == ZipEntry.STORED || entry.method == ZipEntry.DEFLATED, "Unsupported ZIP compression")
                val limit = if (entry.name == "manifest.json") MAX_MANIFEST_BYTES else MAX_DATA_BYTES
                checkBackup(entry.size <= limit, "Archive entry exceeds the size limit")
                entries[entry.name] = limitedBytes(zip, limit)
                zip.closeEntry()
            }
        }
        checkBackup(entries.keys == setOf("manifest.json", "data.json"), "Backup is missing required files")
        val manifest = json.decodeFromString<Manifest>(utf8(entries.getValue("manifest.json")))
        checkBackup(manifest.format == "nina-backup" && manifest.dataFile == "data.json", "Unsupported backup format")
        checkBackup(manifest.schemaVersion == 1, "Unsupported backup schema")
        val data = entries.getValue("data.json")
        checkBackup(manifest.dataBytes == data.size && manifest.dataBytes in 0..MAX_DATA_BYTES, "Backup length mismatch")
        checkBackup(manifest.sha256.matches(Regex("[0-9a-f]{64}")) && hash(data) == manifest.sha256, "Backup checksum mismatch")
        val snapshot = json.decodeFromString<Snapshot>(utf8(data))
        validate(snapshot)
        checkBackup(manifest.books == snapshot.books.size && manifest.sources == snapshot.sources.size &&
            manifest.positions == snapshot.positions.size && manifest.sessions == snapshot.sessions.size &&
            manifest.annotations == snapshot.annotations.size, "Backup record count mismatch")
        snapshot
    }

    fun writeBundle(snapshot: Snapshot, attachments: List<BackupAttachment>, output: OutputStream,
        limits: BackupBundleLimits = BackupBundleLimits()) = BackupBundle.write(snapshot, attachments, output, limits)

    fun readBundle(input: InputStream, stagingDirectory: File,
        limits: BackupBundleLimits = BackupBundleLimits()): ValidatedBackup = BackupBundle.read(input, stagingDirectory, limits)

    fun validateSnapshot(snapshot: Snapshot) = guarded { validate(snapshot) }

    private fun validate(snapshot: Snapshot) {
        checkBackup(snapshot.schemaVersion == 1, "Unsupported data schema")
        val total = snapshot.books.size.toLong() + snapshot.sources.size + snapshot.positions.size + snapshot.sessions.size +
            snapshot.annotations.size + snapshot.operations.size + snapshot.conflicts.size
        checkBackup(total <= 100_000, "Too many records")
        unique(snapshot.books.map { it.id }, "books")
        unique(snapshot.sources.map { it.id }, "sources")
        unique(snapshot.sessions.map { it.id }, "sessions")
        unique(snapshot.annotations.map { it.id }, "annotations")
        unique(snapshot.operations.map { it.operationId }, "operations")
        val books = snapshot.books.map { it.id }.toSet()
        fun reference(id: String) = checkBackup(id in books, "Record references an unknown book")
        snapshot.books.forEach {
            uuid(it.id)
            text(it.title, 4_096); text(it.author, 4_096); text(it.description, 1_048_576)
            text(it.language, 128); text(it.series, 4_096); text(it.volume, 128); text(it.contentVersion, 512)
            checkBackup(it.direction in setOf("auto", "ltr", "rtl"), "Invalid reading direction")
            checkBackup(it.updatedAt >= 0 && (it.year == null || it.year in 0..9999), "Invalid book metadata")
            checkBackup((it.startedAt == null || it.startedAt >= 0) &&
                (it.finishedAt == null || it.finishedAt >= 0) &&
                (it.startedAt == null || it.finishedAt == null || it.finishedAt >= it.startedAt),
                "Invalid book dates")
            checkBackup(it.tags.size <= 1_000 && it.shelves.size <= 1_000, "Too many book labels")
            (it.tags + it.shelves).forEach { label -> text(label, 1_024) }
        }
        snapshot.sources.forEach {
            uuid(it.id); reference(it.bookId); text(it.uri, 16_384)
            checkBackup(it.sha256.isEmpty() || it.sha256.matches(Regex("[a-fA-F0-9]{64}")), "Invalid source checksum")
            checkBackup(it.size >= 0 && it.modifiedAt >= 0, "Invalid source metadata")
        }
        checkBackup(snapshot.positions.map { it.bookId to it.deviceId }.distinct().size == snapshot.positions.size, "Duplicate reading position")
        snapshot.positions.forEach {
            reference(it.bookId); device(it.deviceId); text(it.locator, 524_288); progression(it.progression)
            checkBackup(it.updatedAt >= 0, "Invalid position timestamp")
        }
        snapshot.sessions.forEach {
            uuid(it.id); reference(it.bookId); device(it.deviceId); progression(it.startProgress); progression(it.endProgress)
            checkBackup(it.startedAt >= 0 && it.endedAt >= it.startedAt && it.activeMillis >= 0, "Invalid session duration")
        }
        snapshot.annotations.forEach {
            uuid(it.id); reference(it.bookId); text(it.note, 1_048_576); text(it.quote, 1_048_576); text(it.locator, 524_288)
            text(it.contentVersion, 512)
            checkBackup(it.createdAt >= 0 && it.updatedAt >= 0 && it.version >= 1, "Invalid annotation version")
        }
        snapshot.operations.forEach(::validateOperation)
        snapshot.conflicts.forEach { conflict ->
            checkBackup(conflict.versions.size >= 2, "Invalid conflict")
            unique(conflict.versions.map { it.operationId }, "conflict versions")
            conflict.versions.forEach {
                validateOperation(it)
                checkBackup(it.entity == conflict.entity && it.entityId == conflict.entityId && it.field == conflict.field,
                    "Conflict has mismatched records")
            }
        }
        val settings = snapshot.settings
        checkBackup(settings.fontSizeSp.isFinite() && settings.fontSizeSp in 8f..96f && settings.lineHeight.isFinite() &&
            settings.lineHeight in .8f..4f && settings.marginsDp in 0..200 && settings.inactivityTimeoutMillis in 300_000..1_800_000 &&
            settings.refreshEveryPages in 0..10_000 && settings.fontWeight in 100..900 &&
            settings.contrast.isFinite() && settings.contrast in .1f..5f, "Invalid reader settings")
        text(settings.fontFamily, 128)
        checkBackup(settings.alignment in setOf("start", "end", "left", "right", "center", "justify"), "Invalid text alignment")
    }

    private fun validateOperation(operation: SyncOperation) {
        uuid(operation.operationId); device(operation.deviceId); text(operation.entityId, 1_024)
        checkBackup(operation.entityId.isNotBlank() && operation.field.matches(Regex("[A-Za-z][A-Za-z0-9]*")), "Invalid operation target")
        checkBackup(operation.baseVersion >= 0 && operation.version > operation.baseVersion && operation.timestamp >= 0, "Invalid operation version")
        operation.baseOperationId?.let(::uuid)
        checkBackup(operation.parentOperationIds.size <= 1_000, "Too many operation parents")
        operation.parentOperationIds.forEach(::uuid)
        text(operation.value, 1_048_576)
        if (operation.value.isNotEmpty()) json.parseToJsonElement(operation.value)
        checkBackup(operation.deleted || operation.value.isNotEmpty(), "Operation has no value")
    }

    private fun validateDirectory(bytes: ByteArray) {
        // Require one complete, non-spanned ZIP with a central directory, rather than accepting truncated local entries.
        checkBackup(bytes.size >= 22, "Invalid ZIP archive")
        val end = bytes.size - 22
        checkBackup(u32(bytes, end) == 0x06054b50L && u16(bytes, end + 20) == 0, "Incomplete or unsupported ZIP archive")
        checkBackup(u16(bytes, end + 4) == 0 && u16(bytes, end + 6) == 0 && u16(bytes, end + 8) == 2 && u16(bytes, end + 10) == 2,
            "Unexpected ZIP structure")
        val directorySize = u32(bytes, end + 12)
        val directoryOffset = u32(bytes, end + 16)
        checkBackup(directoryOffset + directorySize == end.toLong() && directoryOffset <= end, "Invalid central directory")
        var cursor = directoryOffset.toInt()
        val names = mutableSetOf<String>()
        val localOffsets = mutableSetOf<Long>()
        repeat(2) {
            checkBackup(cursor + 46 <= end && u32(bytes, cursor) == 0x02014b50L, "Invalid central directory entry")
            val flags = u16(bytes, cursor + 8)
            val method = u16(bytes, cursor + 10)
            val nameLength = u16(bytes, cursor + 28)
            val extraLength = u16(bytes, cursor + 30)
            val commentLength = u16(bytes, cursor + 32)
            val localOffset = u32(bytes, cursor + 42)
            val next = cursor.toLong() + 46 + nameLength + extraLength + commentLength
            checkBackup(next <= end && extraLength <= 4_096 && commentLength == 0 && flags and 1 == 0 && method in setOf(0, 8), "Unsupported ZIP entry")
            checkBackup(u16(bytes, cursor + 34) == 0 && localOffset < directoryOffset && localOffsets.add(localOffset), "Invalid ZIP local entry")
            checkBackup(u32(bytes, cursor + 38).ushr(16).and(0xF000) != 0xA000L, "ZIP links are not allowed")
            val name = utf8(bytes.copyOfRange(cursor + 46, cursor + 46 + nameLength))
            checkBackup(name in setOf("manifest.json", "data.json") && names.add(name), "Unexpected or duplicate ZIP path")
            val maxSize = if (name == "manifest.json") MAX_MANIFEST_BYTES else MAX_DATA_BYTES
            checkBackup(u32(bytes, cursor + 24) <= maxSize && u32(bytes, cursor + 20) <= MAX_ARCHIVE_BYTES, "ZIP entry exceeds the size limit")
            val local = localOffset.toInt()
            checkBackup(local + 30 <= directoryOffset && u32(bytes, local) == 0x04034b50L, "Invalid local header")
            val localNameLength = u16(bytes, local + 26)
            val localExtraLength = u16(bytes, local + 28)
            checkBackup(local.toLong() + 30 + localNameLength + localExtraLength <= directoryOffset, "Invalid local header length")
            checkBackup(utf8(bytes.copyOfRange(local + 30, local + 30 + localNameLength)) == name && u16(bytes, local + 8) == method &&
                u16(bytes, local + 6) == flags, "ZIP headers disagree")
            cursor = next.toInt()
        }
        checkBackup(cursor == end && names == setOf("manifest.json", "data.json"), "Unexpected central directory content")
    }

    private fun limitedBytes(input: InputStream, limit: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream(minOf(limit, 8_192))
        val buffer = ByteArray(8_192)
        var total = 0
        while (true) {
            val read = input.read(buffer, 0, minOf(buffer.size, limit - total + 1))
            if (read < 0) break
            if (read == 0) {
                val value = input.read()
                if (value < 0) break
                checkBackup(total < limit, "Backup exceeds the size limit")
                output.write(value); total++
            } else {
                total += read
                checkBackup(total <= limit, "Backup exceeds the size limit")
                output.write(buffer, 0, read)
            }
        }
        return output.toByteArray()
    }

    private fun u16(bytes: ByteArray, offset: Int): Int {
        checkBackup(offset >= 0 && offset + 2 <= bytes.size, "Invalid ZIP offset")
        return (bytes[offset].toInt() and 255) or ((bytes[offset + 1].toInt() and 255) shl 8)
    }
    private fun u32(bytes: ByteArray, offset: Int): Long = u16(bytes, offset).toLong() or (u16(bytes, offset + 2).toLong() shl 16)
    private fun utf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    private fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun unique(ids: List<String>, label: String) = checkBackup(ids.distinct().size == ids.size, "Duplicate $label")
    private fun uuid(id: String) { checkBackup(runCatching { UUID.fromString(id).toString() == id.lowercase() }.getOrDefault(false), "Invalid UUID") }
    private fun device(id: String) { checkBackup(id.isNotBlank(), "Missing device id"); text(id, 512) }
    private fun text(value: String, limit: Int) = checkBackup(value.length <= limit, "Text exceeds the size limit")
    private fun progression(value: Double) = checkBackup(value.isFinite() && value in 0.0..1.0, "Invalid reading progression")
    private fun checkBackup(condition: Boolean, message: String) { if (!condition) throw BackupException(message) }
    private inline fun <T> guarded(block: () -> T): T = try { block() } catch (error: BackupException) { throw error }
        catch (error: Exception) { throw BackupException("Cannot process backup: ${error.message ?: error.javaClass.simpleName}", error) }
}
