package org.nina.app.sync

import android.content.Context
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.nina.app.data.NinaRepository
import org.nina.core.SyncEntity

data class DriveStatus(val connected: Boolean = false, val working: Boolean = false, val lastAttempt: Long? = null,
    val lastSuccess: Long? = null, val pending: Int = 0, val error: String? = null, val folderId: String? = null)

internal class DriveStore(context: Context) {
    val prefs = context.getSharedPreferences("nina-drive", Context.MODE_PRIVATE)
    init {
        synchronized(flow) {
            if (!initialized) { flow.value = DriveStatus(connected = connected, lastAttempt = time("attempt"), lastSuccess = time("success"),
                folderId = prefs.getString("folder", null), error = prefs.getString("error", null)); initialized = true }
        }
    }
    val connected get() = prefs.getBoolean("connected", false)
    fun time(key: String): Long? = prefs.getLong(key, 0).takeIf { it > 0 }
    fun connected(value: Boolean) { check(prefs.edit().putBoolean("connected", value).commit()); flow.update { it.copy(connected = value) } }
    fun error(message: String?) { check(prefs.edit().putString("error", message).commit()); flow.update { it.copy(error = message, working = false) } }
    fun attempt() { val now = System.currentTimeMillis(); check(prefs.edit().putLong("attempt", now).commit()); flow.update { it.copy(lastAttempt = now, working = true, error = null) } }
    fun receipts(folder: String, kind: String): Set<String> = prefs.getStringSet("$folder:$kind", emptySet()).orEmpty().toSet()
    fun acknowledge(folder: String, kind: String, ids: Collection<String>) {
        val all = receipts(folder, kind) + ids
        require(all.size <= 100_000) { "Drive receipt limit reached" }
        check(prefs.edit().putStringSet("$folder:$kind", all).commit()) { "Unable to persist sync receipts" }
    }
    companion object {
        val flow = MutableStateFlow(DriveStatus())
        val state = flow.asStateFlow()
        private var initialized = false
        @Volatile var generation: Long = 0
    }
}

internal class DriveSyncEngine(private val context: Context, private val repository: NinaRepository) {
    private val store = DriveStore(context)

    suspend fun run(token: String, generation: Long = DriveStore.generation) = mutex.withLock { withContext(Dispatchers.IO) {
        if (!store.connected || generation != DriveStore.generation) return@withContext
        val coroutine = currentCoroutineContext()
        val active = {
            coroutine.ensureActive()
            if (!store.connected || generation != DriveStore.generation) throw CancellationException("Drive disconnected")
        }
        store.attempt()
        try {
            val drive = DriveRestClient(token, active)
            // Looking up the stored id in a marked folder listing also validates it in the currently authorized account.
            val folders = drive.folders()
            val oldFolder = store.prefs.getString("folder", null)
            val folder = folders.firstOrNull { it.id == oldFolder }?.id ?: folders.firstOrNull()?.id ?: drive.createFolder()
            active()
            check(store.prefs.edit().putString("folder", folder).commit())
            DriveStore.flow.update { it.copy(folderId = folder) }
            val includeAnnotations = repository.snapshot().settings.syncAnnotations
            val seen = store.receipts(folder, "downloaded")
            val incoming = mutableListOf<org.nina.core.SyncOperation>()
            val downloaded = mutableListOf<String>()
            var totalBytes = 0L
            // First-time folder creation can race across devices. Read every app-marked folder so journals converge.
            val remoteFiles = (folders.map { it.id } + folder).distinct().flatMap { drive.chunks(it) }.distinctBy { it.id }.sortedBy { it.id }
            require(remoteFiles.size <= 10_000) { "Too many Drive sync files" }
            for (file in remoteFiles) {
                if (file.id in seen || (!includeAnnotations && file.properties["category"] == "annotations")) continue
                require(file.properties["schema"] == "1") { "Unsupported Drive sync schema" }
                val bytes = drive.download(file.id)
                totalBytes += bytes.size
                require(totalBytes <= 64L * 1024 * 1024) { "Drive sync exceeds the download limit" }
                val chunk = DriveChunkCodec.decode(bytes)
                require(chunk.chunkId == file.properties["chunkId"]) { "Drive chunk identity mismatch" }
                require(file.properties["category"] in setOf("reading", "annotations")) { "Unknown Drive data category" }
                require(chunk.operations.all { (it.entity == SyncEntity.ANNOTATION) == (file.properties["category"] == "annotations") }) { "Drive category mismatch" }
                incoming += chunk.operations.filter { DriveChunkCodec.eligibleOperation(it, includeAnnotations) }
                require(incoming.size <= 100_000) { "Drive sync exceeds the operation limit" }
                downloaded += file.id
            }
            active()
            // All new chunks are validated before one transaction; reducer orders BOOK before dependent records.
            if (incoming.isNotEmpty()) {
                repository.applyOperations(incoming)
                active()
                store.acknowledge(folder, "uploaded", incoming.map { it.operationId })
            }
            store.acknowledge(folder, "downloaded", downloaded)
            val journal = DriveChunkCodec.journal(repository.snapshot(), includeAnnotations)
            val uploaded = store.receipts(folder, "uploaded")
            val outstanding = journal.filter { it.operationId !in uploaded }
            DriveStore.flow.update { it.copy(pending = outstanding.size) }
            val draftDir = File(context.filesDir, "drive-drafts/${UUID.nameUUIDFromBytes(folder.toByteArray(Charsets.UTF_8))}").apply { check(mkdirs() || isDirectory) }
            val drafts = draftDir.listFiles().orEmpty().filter { it.extension == "json" }.sortedBy { it.name }
            require(drafts.size <= 10_000) { "Too many pending Drive chunks" }
            val draftOps = mutableSetOf<String>()
            for (draft in drafts) {
                require(draft.length() <= DriveChunkCodec.MAX_BYTES) { "Pending Drive chunk exceeds the size limit" }
                val chunk = DriveChunkCodec.decode(draft.readBytes())
                if (!includeAnnotations && chunk.operations.any { it.entity == SyncEntity.ANNOTATION }) continue
                // A local draft may predate a checkpoint fix. Rebuild its eligible records rather than upload it.
                if (chunk.operations.any { !DriveChunkCodec.eligibleOperation(it, includeAnnotations = true) }) {
                    check(draft.delete()) { "Unable to discard unfinished-session draft" }
                    continue
                }
                draftOps += chunk.operations.map { it.operationId }
            }
            val newOperations = outstanding.filter { it.operationId !in draftOps }
            for (category in listOf(false, true)) {
                val eligible = newOperations.filter { (it.entity == SyncEntity.ANNOTATION) == category }
                for (bytes in DriveChunkCodec.split(eligible)) {
                    val chunk = DriveChunkCodec.decode(bytes)
                    val target = File(draftDir, "${chunk.chunkId}.json")
                    // Atomic local write freezes retries even when later local edits change batch boundaries.
                    val temporary = File(draftDir, "${chunk.chunkId}.tmp")
                    temporary.outputStream().use { it.write(bytes); it.flush() }
                    check(temporary.renameTo(target)) { "Unable to persist pending Drive chunk" }
                }
            }
            for (draft in draftDir.listFiles().orEmpty().filter { it.extension == "json" }.sortedBy { it.name }) {
                active()
                val bytes = draft.readBytes(); val chunk = DriveChunkCodec.decode(bytes)
                // Recheck the current choice before every upload, including drafts created before disabling notes.
                if (chunk.operations.any { it.entity == SyncEntity.ANNOTATION } && !repository.snapshot().settings.syncAnnotations) continue
                if (chunk.operations.all { it.operationId in store.receipts(folder, "uploaded") }) { check(draft.delete()); continue }
                val existing = drive.chunk(folder, chunk.chunkId)
                val remoteId = if (existing != null) {
                    require(DriveChunkCodec.decode(drive.download(existing.id)).chunkId == chunk.chunkId) { "Existing Drive chunk checksum mismatch" }
                    existing.id
                } else drive.upload(folder, bytes, chunk, repository.deviceId)
                active()
                store.acknowledge(folder, "uploaded", chunk.operations.map { it.operationId })
                store.acknowledge(folder, "downloaded", listOf(remoteId))
                check(draft.delete()) { "Unable to remove completed local draft" }
                val completed = store.receipts(folder, "uploaded")
                DriveStore.flow.update { it.copy(pending = journal.count { op -> op.operationId !in completed }) }
            }
            active()
            val success = System.currentTimeMillis()
            check(store.prefs.edit().putLong("success", success).remove("error").commit())
            DriveStore.flow.update { it.copy(working = false, lastSuccess = success, error = null) }
        } catch (cancelled: CancellationException) {
            DriveStore.flow.update { it.copy(working = false) }; throw cancelled
        } catch (error: Exception) {
            store.error(driveError(error)); throw error
        }
    } }

    companion object { val mutex = Mutex() }
}

internal fun driveError(error: Exception): String = when (error) {
    is DriveHttpException -> when (error.status) {
        401 -> "ההרשאה ל-Google Drive פגה, יש להתחבר מחדש"
        403 -> "Google Drive דחה את הבקשה, בדקו הרשאות, מכסה והפעלת Drive API בפרויקט"
        418 -> "הגישה ל-Google Drive נחסמה, ייתכן בגלל סינון נטפרי"
        429 -> "Google Drive מגביל כרגע בקשות, ניסיון נוסף יתבצע בהמשך"
        else -> "הסנכרון נכשל ב-Google Drive (${error.status}), הנתונים נשמרו במכשיר"
    }
    is javax.net.ssl.SSLException -> "חיבור מאובטח ל-Drive נכשל, בדקו את אישור הסינון של נטפרי ואת הרשת"
    is java.io.IOException -> "אין חיבור זמין ל-Google Drive, הנתונים נשמרו במכשיר"
    is IllegalArgumentException -> "נתוני הסנכרון לא עברו אימות, הנתונים המקומיים נשמרו"
    else -> "הסנכרון לא הושלם, הנתונים המקומיים נשמרו"
}
