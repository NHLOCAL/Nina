package org.nina.app.documents

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.*
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import org.nina.app.NinaApplication
import org.nina.app.data.NinaRepository
import org.nina.core.*

class LibraryScanner(private val context: Context, private val repository: NinaRepository) {
    suspend fun importFile(uri: Uri, displayName: String = Documents.name(context, uri), targetBookId: String? = null): Book = withContext(Dispatchers.IO) {
        val doc = DocumentFile.fromSingleUri(context, uri)
        val existing = repository.snapshot()
        val source = existing.sources.filter { it.uri == uri.toString() }.let { list -> list.firstOrNull { it.available } ?: list.firstOrNull() }
        val size = doc?.length() ?: 0; val modified = doc?.lastModified() ?: 0
        if (targetBookId == null && source != null && size > 0 && modified > 0 && source.size == size && source.modifiedAt == modified) {
            repository.addSource(source.copy(available = true))
            val known = existing.books.first { it.id == source.bookId }
            if (known.hidden) repository.updateBook(known.copy(hidden = false))
            if (!CoverStore(context).file(known.id).isFile) runCatching {
                val metadata = Documents.metadata(context, uri, displayName, known.format)
                metadata.coverBytes?.let { CoverStore(context).put(known.id, it) }
                if (!known.metadataEdited) repository.updateBook(known.copy(title = metadata.title, author = metadata.author, language = metadata.language, hidden = false))
            }
            return@withContext known.copy(hidden = false)
        }
        val format = Documents.format(context, uri, displayName)
        val digest = MessageDigest.getInstance("SHA-256")
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val buffer = ByteArray(65536); var total = 0L
            while (true) { currentCoroutineContext().ensureActive(); val n = stream.read(buffer); if (n < 0) break; total += n; require(total <= 512L * 1024 * 1024) { "קובץ גדול מ-512 MB אינו נתמך כרגע" }; digest.update(buffer, 0, n) }
        } ?: error("אין גישה לקובץ. יש לבחור אותו מחדש")
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        existing.sources.filter { it.uri == uri.toString() && it.sha256 != hash }.forEach { repository.addSource(it.copy(available = false)) }
        val target = targetBookId?.let { id -> existing.books.find { it.id == id } ?: error("רשומת הספר לשיוך אינה קיימת") }
        require(target == null || target.contentVersion == hash && target.format == format) { "הקובץ שנבחר אינו אותה מהדורה. בחרו קובץ זהה כדי לשמר את המיקומים וההערות" }
        val sourceMatch = existing.sources.find { it.sha256 == hash }?.let { found -> existing.books.find { it.id == found.bookId } }
        val recovered = existing.books.filter { it.contentVersion == hash && it.format == format }
        require(target != null || sourceMatch != null || recovered.size <= 1) { "נמצאו כמה רשומות מתאימות. פתחו את פרטי הספר הרצוי ובחרו שיוך קובץ" }
        val matchingBook = target ?: sourceMatch ?: recovered.singleOrNull()
        if (matchingBook != null) {
            existing.sources.filter { it.uri == uri.toString() && it.sha256 != hash }.forEach { repository.addSource(it.copy(available = false)) }
            repository.addSource(FileSource(id = source?.takeIf { it.sha256 == hash }?.id ?: UUID.randomUUID().toString(), bookId = matchingBook.id, uri = uri.toString(), sha256 = hash, size = size, modifiedAt = modified, available = true))
            if (matchingBook.hidden) repository.updateBook(matchingBook.copy(hidden = false))
            if (!CoverStore(context).file(matchingBook.id).isFile) runCatching { Documents.metadata(context, uri, displayName, format).coverBytes?.let { CoverStore(context).put(matchingBook.id, it) } }
            return@withContext matchingBook.copy(hidden = false)
        }
        val metadata = Documents.metadata(context, uri, displayName, format)
        // A changed source becomes a separate content version; existing anchors are retained.
        val book = Book(title = metadata.title, author = metadata.author, format = format, language = metadata.language, contentVersion = hash, updatedAt = System.currentTimeMillis())
        metadata.coverBytes?.let { runCatching { CoverStore(context).put(book.id, it) } }
        existing.sources.filter { it.uri == uri.toString() }.forEach { repository.addSource(it.copy(available = false)) }
        repository.addImported(book, FileSource(bookId = book.id, uri = uri.toString(), sha256 = hash, size = size, modifiedAt = modified, available = true))
        return@withContext book
    }

    suspend fun scan(tree: Uri, progress: suspend (Int, String) -> Unit): List<String> {
        val root = DocumentFile.fromTreeUri(context, tree) ?: error("לא ניתן לפתוח את התיקייה. יש לבחור אותה מחדש")
        require(root.canRead()) { "הרשאת התיקייה אינה זמינה. יש לבחור אותה מחדש" }
        val seen = mutableSetOf<String>(); var count = 0; val errors = mutableListOf<String>()
        suspend fun visit(folder: DocumentFile, depth: Int) {
            require(depth <= 32) { "תיקיות עמוקות מ-32 רמות אינן נתמכות" }
            currentCoroutineContext().ensureActive()
            for (file in folder.listFiles()) {
                currentCoroutineContext().ensureActive()
                if (file.isDirectory) visit(file, depth + 1)
                else if (file.name?.substringAfterLast('.', "")?.lowercase() in listOf("epub", "pdf", "txt", "docx")) {
                    seen.add(file.uri.toString())
                    progress(++count, file.name.orEmpty().take(200))
                    try { importFile(file.uri, file.name ?: "ספר") }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (permission: SecurityException) { throw permission }
                    catch (failure: Exception) { if (errors.size < 5) errors += "${file.name.orEmpty().take(120)}: ${org.nina.app.UserErrors.describe(failure)}" }
                }
            }
        }
        withContext(Dispatchers.IO) { visit(root, 0) }
        // Only a successfully completed scan marks missing files. Cancellation never removes records.
        val treeId = android.provider.DocumentsContract.getTreeDocumentId(tree)
        repository.snapshot().sources.forEach { source ->
            val sourceId = runCatching { android.provider.DocumentsContract.getDocumentId(Uri.parse(source.uri)) }.getOrNull()
            val belongs = Uri.parse(source.uri).authority == tree.authority && sourceId != null && (sourceId == treeId || sourceId.startsWith("$treeId/"))
            if (belongs && source.uri !in seen) repository.addSource(source.copy(available = false))
        }
        return errors
    }
}

class ScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val tree = Uri.parse(inputData.getString("tree") ?: return Result.failure())
        val errors = LibraryScanner(applicationContext, (applicationContext as NinaApplication).repository).scan(tree) { count, name ->
            setProgress(workDataOf("count" to count, "name" to name))
        }
        Result.success(workDataOf("warning" to if (errors.isEmpty()) "" else "הסריקה הסתיימה. חלק מהקבצים לא נוספו:\n${errors.joinToString("\n")}"))
    } catch (cancelled: CancellationException) { throw cancelled }
      catch (error: Exception) { Result.failure(workDataOf("error" to (error.message ?: "הסריקה נכשלה. יש לבדוק הרשאה ולנסות שוב"))) }
}
