package org.nina.core

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable enum class BackupAttachmentType { COVER, BOOK }

data class BackupAttachment(val bookId: String, val type: BackupAttachmentType, val openInputStream: () -> InputStream)

@Serializable
data class BackupAttachmentManifest(
    val bookId: String,
    val type: BackupAttachmentType,
    val path: String,
    val size: Long,
    val sha256: String,
)

data class ValidatedAttachment(val manifest: BackupAttachmentManifest, val stagedFile: File)

data class BackupBundleLimits(
    val maxAttachmentBytes: Long = 512L * 1024 * 1024,
    val maxTotalAttachmentBytes: Long = 512L * 1024 * 1024,
    val maxArchiveBytes: Long = 544L * 1024 * 1024,
    val maxAttachments: Int = 10_000,
)

/** Call close after copying/importing the staged files; this result owns only its fresh batch directory. */
class ValidatedBackup internal constructor(
    val snapshot: Snapshot,
    val attachments: List<ValidatedAttachment>,
    val stagingBatch: File,
) : Closeable {
    override fun close() { removeBatch(stagingBatch) }
}

private const val MAX_METADATA_BYTES = 8 * 1024 * 1024
private const val MAX_MANIFEST_BYTES = 4 * 1024 * 1024
private const val BUFFER_SIZE = 8192
private val HEX_SHA256 = Regex("[0-9a-f]{64}")
private val bundleJson = Json { encodeDefaults = true; ignoreUnknownKeys = false; isLenient = false }

@Serializable
private data class BundleManifest(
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
    val backupFormatVersion: Int = 1,
    val attachments: List<BackupAttachmentManifest> = emptyList(),
)

internal object BackupBundle {
    fun write(snapshot: Snapshot, attachments: List<BackupAttachment>, output: OutputStream, limits: BackupBundleLimits) = guarded {
        validateLimits(limits)
        SnapshotBackup.validateSnapshot(snapshot)
        checked(attachments.size <= limits.maxAttachments, "Too many backup attachments")
        val books = snapshot.books.associateBy { it.id }
        val paths = mutableSetOf<String>()
        val planned = attachments.map { attachment ->
            val book = books[attachment.bookId] ?: throw BackupException("Attachment references an unknown book")
            val path = expectedPath(book, attachment.type)
            checked(paths.add(path), "Duplicate backup attachment")
            attachment to path
        }
        val data = bundleJson.encodeToString(snapshot).toByteArray(Charsets.UTF_8)
        checked(data.size <= MAX_METADATA_BYTES, "Backup metadata exceeds the size limit")
        val manifestAttachments = ArrayList<BackupAttachmentManifest>(attachments.size)
        var totalBytes = 0L
        // Closing ZIP finalizes its directory while leaving the caller's stream open.
        ZipOutputStream(BoundedOutput(output, limits.maxArchiveBytes)).use { zip ->
            putBytes(zip, "data.json", data)
            for ((attachment, path) in planned) {
                val digest = MessageDigest.getInstance("SHA-256")
                var fileBytes = 0L
                zip.putNextEntry(ZipEntry(path).apply { time = 0 })
                attachment.openInputStream().use { source ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        checked(count <= limits.maxAttachmentBytes - fileBytes, "Attachment exceeds the size limit")
                        checked(count <= limits.maxTotalAttachmentBytes - totalBytes, "Attachments exceed the size limit")
                        zip.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        fileBytes += count
                        totalBytes += count
                    }
                }
                zip.closeEntry()
                manifestAttachments += BackupAttachmentManifest(attachment.bookId, attachment.type, path, fileBytes, digest.hex())
            }
            val manifest = BundleManifest(dataBytes = data.size, sha256 = sha256(data), books = snapshot.books.size,
                sources = snapshot.sources.size, positions = snapshot.positions.size, sessions = snapshot.sessions.size,
                annotations = snapshot.annotations.size, backupFormatVersion = 2, attachments = manifestAttachments)
            val manifestBytes = bundleJson.encodeToString(manifest).toByteArray(Charsets.UTF_8)
            checked(manifestBytes.size <= MAX_MANIFEST_BYTES && data.size + manifestBytes.size <= MAX_METADATA_BYTES,
                "Backup metadata exceeds the size limit")
            putBytes(zip, "manifest.json", manifestBytes)
        }
    }

    fun read(input: InputStream, stagingDirectory: File, limits: BackupBundleLimits): ValidatedBackup = guarded {
        validateLimits(limits)
        checked((stagingDirectory.isDirectory || (!stagingDirectory.exists() && stagingDirectory.mkdirs())) &&
            stagingDirectory.isDirectory, "Cannot create backup staging directory")
        val batch = Files.createTempDirectory(stagingDirectory.toPath(), "nina-backup-").toFile()
        try {
            val archive = File(batch, "archive.zip")
            archive.outputStream().use { destination ->
                val buffer = ByteArray(BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    checked(count <= limits.maxArchiveBytes - total, "Backup archive exceeds the size limit")
                    destination.write(buffer, 0, count)
                    total += count
                }
            }
            val directory = inspectZipDirectory(archive, limits)
            ZipFile(archive, Charsets.UTF_8).use { zip ->
                fun entry(name: String): ZipEntry = zip.getEntry(name) ?: throw BackupException("Missing backup entry")
                val manifestBytes = readBytes(zip, entry("manifest.json"), MAX_MANIFEST_BYTES)
                val dataBytes = readBytes(zip, entry("data.json"), MAX_METADATA_BYTES - manifestBytes.size)
                val manifest = bundleJson.decodeFromString<BundleManifest>(strictUtf8(manifestBytes))
                checked(manifest.format == "nina-backup" && manifest.schemaVersion == 1 && manifest.dataFile == "data.json" &&
                    manifest.backupFormatVersion in 1..2, "Unsupported backup format or schema")
                checked(manifest.dataBytes == dataBytes.size && manifest.sha256.matches(HEX_SHA256) &&
                    manifest.sha256 == sha256(dataBytes), "Backup metadata checksum mismatch")
                val snapshot = bundleJson.decodeFromString<Snapshot>(strictUtf8(dataBytes))
                SnapshotBackup.validateSnapshot(snapshot)
                checked(manifest.books == snapshot.books.size && manifest.sources == snapshot.sources.size &&
                    manifest.positions == snapshot.positions.size && manifest.sessions == snapshot.sessions.size &&
                    manifest.annotations == snapshot.annotations.size, "Backup record count mismatch")
                checked(manifest.attachments.size <= limits.maxAttachments &&
                    (manifest.backupFormatVersion != 1 || manifest.attachments.isEmpty()), "Invalid attachment manifest")
                val books = snapshot.books.associateBy { it.id }
                val declared = mutableSetOf<String>()
                var totalAttachmentBytes = 0L
                for (item in manifest.attachments) {
                    val book = books[item.bookId] ?: throw BackupException("Attachment references an unknown book")
                    checked(item.path == expectedPath(book, item.type) && declared.add(item.path), "Invalid or duplicate attachment path")
                    checked(item.sha256.matches(HEX_SHA256) && item.size >= 0 && item.size <= limits.maxAttachmentBytes &&
                        item.size <= limits.maxTotalAttachmentBytes - totalAttachmentBytes, "Invalid attachment size or checksum")
                    checked(directory.getValue(item.path).uncompressedSize == item.size, "Attachment length mismatch")
                    totalAttachmentBytes += item.size
                }
                checked(directory.keys == declared + setOf("manifest.json", "data.json"), "Unexpected archive path")
                val staged = manifest.attachments.map { item ->
                    val target = File(batch, item.path)
                    checked(target.parentFile.mkdirs() || target.parentFile.isDirectory, "Cannot stage attachment")
                    val digest = MessageDigest.getInstance("SHA-256")
                    target.outputStream().use { destination -> transferVerified(zip, entry(item.path), destination, item.size, digest) }
                    checked(digest.hex() == item.sha256, "Attachment checksum mismatch")
                    ValidatedAttachment(item, target)
                }
                ValidatedBackup(snapshot, staged, batch)
            }
        } catch (error: Exception) {
            removeBatch(batch)
            throw error
        }
    }
}

private fun expectedPath(book: Book, type: BackupAttachmentType): String = when (type) {
    BackupAttachmentType.COVER -> "covers/${book.id}.jpg"
    BackupAttachmentType.BOOK -> "books/${book.id}.${book.format.name.lowercase()}"
}

private fun putBytes(zip: ZipOutputStream, path: String, data: ByteArray) {
    zip.putNextEntry(ZipEntry(path).apply { time = 0 })
    zip.write(data)
    zip.closeEntry()
}

private class BoundedOutput(output: OutputStream, private val limit: Long) : FilterOutputStream(output) {
    private var count = 0L
    override fun write(value: Int) {
        checked(count < limit, "Backup archive exceeds the size limit")
        out.write(value)
        count++
    }
    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        checked(length <= limit - count, "Backup archive exceeds the size limit")
        out.write(bytes, offset, length)
        count += length
    }
    override fun close() { flush() }
}

private data class DirectoryEntry(val crc: Long, val uncompressedSize: Long, val localOffset: Long, val endOffset: Long)

/** Check the complete central directory and matching local headers before trusting ZipFile. */
private fun inspectZipDirectory(archive: File, limits: BackupBundleLimits): Map<String, DirectoryEntry> {
    RandomAccessFile(archive, "r").use { file ->
        val length = file.length()
        checked(length >= 22 && length <= limits.maxArchiveBytes, "Incomplete ZIP archive")
        val end = length - 22
        checked(file.u32(end) == 0x06054b50L && file.u16(end + 20) == 0, "Incomplete or unsupported ZIP archive")
        checked(file.u16(end + 4) == 0 && file.u16(end + 6) == 0, "Spanned ZIP archive is unsupported")
        val entries = file.u16(end + 10)
        checked(entries == file.u16(end + 8) && entries in 2..(limits.maxAttachments + 2), "Invalid ZIP entry count")
        val directorySize = file.u32(end + 12)
        val directoryOffset = file.u32(end + 16)
        checked(directoryOffset + directorySize == end && directoryOffset < end, "Invalid ZIP central directory")
        val result = linkedMapOf<String, DirectoryEntry>()
        var cursor = directoryOffset
        repeat(entries) {
            checked(cursor + 46 <= end && file.u32(cursor) == 0x02014b50L, "Invalid ZIP directory entry")
            val flags = file.u16(cursor + 8)
            val method = file.u16(cursor + 10)
            val crc = file.u32(cursor + 16)
            val compressed = file.u32(cursor + 20)
            val uncompressed = file.u32(cursor + 24)
            val nameLength = file.u16(cursor + 28)
            val extraLength = file.u16(cursor + 30)
            val commentLength = file.u16(cursor + 32)
            val disk = file.u16(cursor + 34)
            val external = file.u32(cursor + 38)
            val localOffset = file.u32(cursor + 42)
            val next = cursor + 46 + nameLength + extraLength + commentLength
            checked(next <= end && nameLength in 1..512 && extraLength <= 4096 && commentLength == 0 && disk == 0 &&
                flags and 0xf7f7 == 0 && method in setOf(0, 8) && compressed != 0xffffffffL &&
                uncompressed != 0xffffffffL && localOffset != 0xffffffffL &&
                external.ushr(16).and(0xf000) in setOf(0L, 0x8000L) && external.and(0x10) == 0L,
                "Unsupported ZIP entry")
            val name = strictUtf8(file.bytes(cursor + 46, nameLength))
            checked(!name.endsWith('/') && result[name] == null, "Duplicate or directory ZIP entry")
            checked(localOffset + 30 <= directoryOffset && file.u32(localOffset) == 0x04034b50L, "Invalid ZIP local entry")
            val localFlags = file.u16(localOffset + 6)
            val localMethod = file.u16(localOffset + 8)
            val localNameLength = file.u16(localOffset + 26)
            val localExtraLength = file.u16(localOffset + 28)
            val dataOffset = localOffset + 30 + localNameLength + localExtraLength
            checked(localFlags == flags && localMethod == method && localExtraLength <= 4096 &&
                dataOffset <= directoryOffset && strictUtf8(file.bytes(localOffset + 30, localNameLength)) == name,
                "ZIP headers disagree")
            val dataEnd = dataOffset + compressed
            checked(dataEnd <= directoryOffset, "ZIP entry exceeds archive")
            val entryEnd = if (flags and 8 != 0) {
                val hasSignature = dataEnd + 4 <= directoryOffset && file.u32(dataEnd) == 0x08074b50L
                val descriptor = dataEnd + if (hasSignature) 4 else 0
                checked(descriptor + 12 <= directoryOffset && file.u32(descriptor) == crc &&
                    file.u32(descriptor + 4) == compressed && file.u32(descriptor + 8) == uncompressed,
                    "Invalid ZIP data descriptor")
                descriptor + 12
            } else {
                checked(file.u32(localOffset + 14) == crc && file.u32(localOffset + 18) == compressed &&
                    file.u32(localOffset + 22) == uncompressed, "ZIP headers disagree")
                dataEnd
            }
            result[name] = DirectoryEntry(crc, uncompressed, localOffset, entryEnd)
            cursor = next
        }
        checked(cursor == end && result.containsKey("manifest.json") && result.containsKey("data.json"),
            "Invalid ZIP directory content")
        var expectedStart = 0L
        result.values.sortedBy { it.localOffset }.forEach {
            checked(it.localOffset == expectedStart, "Overlapping or hidden ZIP content")
            expectedStart = it.endOffset
        }
        checked(expectedStart == directoryOffset, "Hidden ZIP content")
        checked(result.getValue("manifest.json").uncompressedSize <= MAX_MANIFEST_BYTES &&
            result.getValue("data.json").uncompressedSize <= MAX_METADATA_BYTES &&
            result.getValue("manifest.json").uncompressedSize + result.getValue("data.json").uncompressedSize <= MAX_METADATA_BYTES,
            "Backup metadata exceeds the size limit")
        return result
    }
}

private fun readBytes(zip: ZipFile, entry: ZipEntry, limit: Int): ByteArray {
    checked(entry.size in 0..limit.toLong(), "Backup metadata exceeds the size limit")
    val output = ByteArrayOutputStream(minOf(limit, 8192))
    transferVerified(zip, entry, output, limit.toLong(), null)
    return output.toByteArray()
}

private fun transferVerified(zip: ZipFile, entry: ZipEntry, output: OutputStream, maxBytes: Long,
    digest: MessageDigest?): Long {
    val crc = CRC32()
    var total = 0L
    zip.getInputStream(entry).use { source ->
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val count = source.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            checked(count <= maxBytes - total, "ZIP entry exceeds the size limit")
            output.write(buffer, 0, count)
            digest?.update(buffer, 0, count)
            crc.update(buffer, 0, count)
            total += count
        }
    }
    checked(total == entry.size && crc.value == entry.crc, "ZIP entry checksum or length mismatch")
    return total
}

private fun RandomAccessFile.u16(offset: Long): Int {
    checked(offset >= 0 && offset + 2 <= length(), "Invalid ZIP offset")
    seek(offset)
    return readUnsignedByte() or (readUnsignedByte() shl 8)
}

private fun RandomAccessFile.u32(offset: Long): Long = u16(offset).toLong() or (u16(offset + 2).toLong() shl 16)

private fun RandomAccessFile.bytes(offset: Long, size: Int): ByteArray {
    checked(size >= 0 && offset >= 0 && offset + size <= length(), "Invalid ZIP name")
    seek(offset)
    return ByteArray(size).also { readFully(it) }
}

private fun strictUtf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
    .decode(ByteBuffer.wrap(bytes)).toString()

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).hex()
private fun MessageDigest.hex(): String = digest().hex()
private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

private fun validateLimits(limits: BackupBundleLimits) {
    checked(limits.maxAttachmentBytes >= 0 && limits.maxTotalAttachmentBytes >= 0 &&
        limits.maxArchiveBytes >= 0 && limits.maxAttachments in 0..10_000, "Invalid backup limits")
}

private fun checked(condition: Boolean, message: String) { if (!condition) throw BackupException(message) }

private inline fun <T> guarded(block: () -> T): T = try { block() }
    catch (error: BackupException) { throw error }
    catch (error: Exception) { throw BackupException("Cannot process backup: ${error.message ?: error.javaClass.simpleName}", error) }

private fun removeBatch(batch: File) {
    if (!batch.exists()) return
    Files.walkFileTree(batch.toPath(), object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            Files.deleteIfExists(file)
            return FileVisitResult.CONTINUE
        }
        override fun postVisitDirectory(dir: Path, error: java.io.IOException?): FileVisitResult {
            if (error != null) throw error
            Files.deleteIfExists(dir)
            return FileVisitResult.CONTINUE
        }
    })
}
