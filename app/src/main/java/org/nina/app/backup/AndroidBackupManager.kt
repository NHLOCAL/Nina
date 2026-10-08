package org.nina.app.backup

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.nina.app.data.NinaRepository
import org.nina.core.BackupAttachment
import org.nina.core.BackupAttachmentType
import org.nina.core.BackupException
import org.nina.core.FileSource
import org.nina.core.SnapshotBackup
import org.nina.core.SyncEntity
import org.nina.core.ValidatedAttachment
import org.nina.core.ValidatedBackup

private const val MAX_BOOK_BYTES = 512L * 1024 * 1024
private val HASH = Regex("[0-9a-f]{64}")

data class BackupOptions(
    val includeAnnotations: Boolean = true,
    val includeSettings: Boolean = true,
    val includeCovers: Boolean = true,
    val includeBookFiles: Boolean = false,
)

/** Android-owned files are copied in bounded streams; the caller owns both ZIP streams and ValidatedBackup. */
class AndroidBackupManager(private val context: Context, private val repository: NinaRepository) {
    suspend fun export(options: BackupOptions, output: OutputStream) = withContext(Dispatchers.IO) {
        val current = repository.snapshot()
        val snapshot = current.copy(
            annotations = if (options.includeAnnotations) current.annotations else emptyList(),
            operations = if (options.includeAnnotations) current.operations else current.operations.filterNot { it.entity == SyncEntity.ANNOTATION },
            conflicts = if (options.includeAnnotations) current.conflicts else current.conflicts.filterNot { it.entity == SyncEntity.ANNOTATION },
            settingsIncluded = options.includeSettings,
            settings = if (options.includeSettings) current.settings else org.nina.core.ReaderSettings(),
        )
        val attachments = mutableListOf<BackupAttachment>()
        for (book in snapshot.books) {
            if (options.includeCovers) {
                val cover = ownedFile(File(context.filesDir, "covers"), "${book.id}.jpg")
                if (cover.isFile) attachments += BackupAttachment(book.id, BackupAttachmentType.COVER) { cover.inputStream() }
            }
            if (options.includeBookFiles && HASH.matches(book.contentVersion.lowercase())) {
                val source = snapshot.sources.firstOrNull { it.bookId == book.id && it.available &&
                    it.sha256.equals(book.contentVersion, ignoreCase = true) && canOpenSource(it.uri) }
                if (source != null) attachments += BackupAttachment(book.id, BackupAttachmentType.BOOK) {
                    HashCheckingInputStream(openSafeSource(source.uri), book.contentVersion.lowercase())
                }
            }
        }
        SnapshotBackup.writeBundle(snapshot, attachments, output)
    }

    suspend fun `import`(validated: ValidatedBackup, replaceAll: Boolean) = withContext(Dispatchers.IO) {
        // No DB write or existing cover replacement precedes verification and staging of every file.
        val existing = repository.snapshot()
        val incoming = validated.snapshot
        val books = incoming.books.associateBy { it.id }
        val newBooks = File(context.filesDir, "imported-books")
        val covers = File(context.filesDir, "covers")
        ensureDirectory(newBooks)
        ensureDirectory(covers)
        val batch = Files.createTempDirectory(newBooks.toPath(), "batch-").toFile()
        val preparedCovers = mutableListOf<Pair<File, File>>()
        val coverBackups = mutableMapOf<File, File>()
        val movedCovers = mutableListOf<File>()
        val failedCoverRestores = mutableSetOf<File>()
        var databaseCommitted = false
        try {
            var updated = incoming.copy(sources = incoming.sources.map { source ->
                // A source URI in a portable archive is not a grant on this device.
                val local = existing.sources.firstOrNull { it.id == source.id && it.bookId == source.bookId &&
                    it.sha256.equals(source.sha256, ignoreCase = true) && it.uri == source.uri &&
                    it.available && canOpenSource(it.uri) }
                source.copy(available = local != null || isReadableOwnedBook(source.uri, source.sha256.lowercase()) ||
                    isReadablePersistedSource(source))
            })
            for (attachment in validated.attachments) {
                val book = books[attachment.manifest.bookId] ?: throw BackupException("Attachment references an unknown book")
                checkStagedFile(validated, attachment)
                when (attachment.manifest.type) {
                    BackupAttachmentType.BOOK -> {
                        val hash = attachment.manifest.sha256
                        if (!hash.equals(book.contentVersion, ignoreCase = true) || !HASH.matches(hash))
                            throw BackupException("Book file does not match its content version")
                        val reusable = (existing.sources + updated.sources).firstOrNull { it.bookId == book.id &&
                            it.sha256.equals(hash, ignoreCase = true) && isReadableOwnedBook(it.uri, hash) }
                        val source = if (reusable != null) reusable.copy(available = true) else {
                            val target = ownedFile(batch, "${book.id}.${book.format.name.lowercase()}")
                            copyVerified(attachment, target)
                            val stableId = UUID.nameUUIDFromBytes("nina-import:${book.id}:$hash".toByteArray()).toString()
                            FileSource(
                                id = stableId.takeUnless { id -> (existing.sources + updated.sources).any { it.id == id && (it.bookId != book.id || !it.sha256.equals(hash, true)) } }
                                    ?: UUID.randomUUID().toString(),
                                bookId = book.id, uri = Uri.fromFile(target).toString(), sha256 = hash,
                                size = attachment.manifest.size, available = true,
                            )
                        }
                        updated = updated.copy(sources = updated.sources.filterNot { it.id == source.id } + source)
                    }
                    BackupAttachmentType.COVER -> {
                        if (attachment.manifest.size > 4L * 1024 * 1024) throw BackupException("Cover exceeds the size limit")
                        val prepared = ownedFile(covers, ".${book.id}.${UUID.randomUUID()}.tmp")
                        copyVerified(attachment, prepared)
                        val destination = ownedFile(covers, "${book.id}.jpg")
                        if (destination.isFile) {
                            val rollback = ownedFile(covers, ".${book.id}.${UUID.randomUUID()}.rollback")
                            coverBackups[destination] = rollback
                            Files.copy(destination.toPath(), rollback.toPath())
                        }
                        preparedCovers += prepared to destination
                    }
                }
            }
            // Repository import is one Room transaction. Its validation happens before any row changes.
            repository.importSnapshot(updated, replaceAll) {
                // Rows remain uncommitted until every prepared cover move succeeds.
                preparedCovers.forEach { (prepared, destination) ->
                    Files.move(prepared.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    movedCovers += destination
                }
            }
            databaseCommitted = true
            if (batch.listFiles().isNullOrEmpty()) batch.delete()
        } catch (error: Exception) {
            // A committed database may already reference this batch. Never remove its books afterward.
            if (!databaseCommitted) deleteBatch(batch)
            else if (batch.listFiles().isNullOrEmpty()) batch.delete()
            movedCovers.asReversed().forEach { destination ->
                runCatching {
                    val rollback = coverBackups[destination]
                    if (rollback != null) Files.move(rollback.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING)
                    else Files.deleteIfExists(destination.toPath())
                }.onFailure { failure ->
                    coverBackups[destination]?.let(failedCoverRestores::add)
                    error.addSuppressed(failure)
                }
            }
            preparedCovers.forEach { (prepared, _) -> prepared.delete() }
            throw error
        } finally {
            coverBackups.values.filterNot { it in failedCoverRestores }.forEach { it.delete() }
        }
    }

    private fun canOpenSource(uriText: String): Boolean = runCatching { openSafeSource(uriText).use { it.read() }; true }.getOrDefault(false)

    private fun openSafeSource(uriText: String): InputStream {
        val uri = Uri.parse(uriText)
        if (uri.scheme == "file") {
            val file = File(uri.path ?: throw BackupException("Invalid book file URI")).canonicalFile
            val roots = listOf(context.filesDir.canonicalFile, context.cacheDir.canonicalFile)
            if (roots.none { file.toPath().startsWith(it.toPath()) } || !file.isFile)
                throw BackupException("Book file is outside app storage")
        } else if (uri.scheme != "content") throw BackupException("Unsupported book URI")
        return context.contentResolver.openInputStream(uri) ?: throw BackupException("Book file is unavailable")
    }

    private fun isReadableOwnedBook(uriText: String, expectedHash: String): Boolean = runCatching {
        if (!HASH.matches(expectedHash)) return false
        val uri = Uri.parse(uriText)
        if (uri.scheme != "file") return false
        val root = File(context.filesDir, "imported-books").canonicalFile
        val file = File(uri.path ?: return false).canonicalFile
        if (!file.toPath().startsWith(root.toPath()) || !file.isFile) return false
        file.inputStream().use { stream -> digest(stream, MAX_BOOK_BYTES).first == expectedHash }
    }.getOrDefault(false)

    private fun isReadablePersistedSource(source: FileSource): Boolean = runCatching {
        if (!HASH.matches(source.sha256.lowercase())) return false
        val uri = Uri.parse(source.uri)
        if (uri.scheme != "content" || context.contentResolver.persistedUriPermissions.none {
                it.isReadPermission && it.uri == uri
            }) return false
        openSafeSource(source.uri).use { stream -> digest(stream, MAX_BOOK_BYTES).first == source.sha256.lowercase() }
    }.getOrDefault(false)

    private fun checkStagedFile(validated: ValidatedBackup, attachment: ValidatedAttachment) {
        val root = validated.stagingBatch.canonicalFile.toPath()
        val path = attachment.stagedFile.canonicalFile.toPath()
        if (!path.startsWith(root) || !attachment.stagedFile.isFile) throw BackupException("Invalid staged attachment")
    }

    private fun copyVerified(attachment: ValidatedAttachment, destination: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            destination.outputStream().use { output ->
                attachment.stagedFile.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        if (count > MAX_BOOK_BYTES - total || count > attachment.manifest.size - total)
                            throw BackupException("Attachment exceeds its declared size")
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        total += count
                    }
                }
            }
            if (total != attachment.manifest.size || digest.hex() != attachment.manifest.sha256)
                throw BackupException("Attachment changed after validation")
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
    }

    private fun ownedFile(directory: File, name: String): File {
        checkPrivateDirectory(directory)
        val target = File(directory, name).canonicalFile
        if (target.parentFile != directory.canonicalFile) throw BackupException("Invalid private file path")
        return target
    }

    private fun ensureDirectory(directory: File) {
        checkPrivateDirectory(directory)
        if ((!directory.isDirectory && !directory.mkdirs()) || !directory.isDirectory)
            throw BackupException("Cannot create private backup directory")
    }

    private fun checkPrivateDirectory(directory: File) {
        if (!directory.canonicalFile.toPath().startsWith(context.filesDir.canonicalFile.toPath()))
            throw BackupException("Private backup directory is outside app storage")
    }

    private fun deleteBatch(batch: File) { batch.walkBottomUp().forEach { it.delete() } }

    private class HashCheckingInputStream(input: InputStream, private val expectedHash: String) : FilterInputStream(input) {
        private val digest = MessageDigest.getInstance("SHA-256")
        private var count = 0L
        private var finished = false
        override fun read(): Int {
            val value = super.read()
            if (value < 0) finish() else { count++; if (count > MAX_BOOK_BYTES) throw BackupException("Book exceeds the size limit"); digest.update(value.toByte()) }
            return value
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val value = super.read(buffer, offset, length)
            if (value < 0) finish() else if (value > 0) {
                count += value
                if (count > MAX_BOOK_BYTES) throw BackupException("Book exceeds the size limit")
                digest.update(buffer, offset, value)
            }
            return value
        }
        private fun finish() {
            if (!finished) {
                finished = true
                if (digest.hex() != expectedHash) throw BackupException("Book file does not match its content version")
            }
        }
    }

}

private fun MessageDigest.hex(): String = digest().joinToString("") { "%02x".format(it) }

private fun digest(stream: InputStream, limit: Long): Pair<String, Long> {
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var size = 0L
    while (true) {
        val count = stream.read(buffer)
        if (count < 0) break
        if (count > limit - size) throw BackupException("Book exceeds the size limit")
        hash.update(buffer, 0, count)
        size += count
    }
    return hash.hex() to size
}
