package org.nina.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.work.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.nina.app.documents.*
import org.nina.app.reader.EpubReaderActivity
import org.nina.app.reader.PdfReaderActivity
import org.nina.app.ui.NinaApp
import org.nina.app.sync.DriveSyncCoordinator
import org.nina.app.backup.AndroidBackupManager
import org.nina.app.backup.BackupOptions
import org.nina.app.fonts.FontCatalog
import org.nina.core.*

class MainActivity : ComponentActivity() {
    val repository get() = (application as NinaApplication).repository
    val message = MutableStateFlow<String?>(null)
    val incomingBackup = MutableStateFlow<ValidatedBackup?>(null)
    val restoring = MutableStateFlow(false)
    lateinit var drive: DriveSyncCoordinator
        private set
    private var exportKind = "backup"
    private var relinkBookId: String? = null
    var includeAnnotations = true
    var backupOptions = BackupOptions()
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> val target = relinkBookId; relinkBookId = null; uri?.let { persist(it); importFile(it, true, target) } }
    private val pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let {
        persist(it)
        val prefs = getSharedPreferences("nina-folders", MODE_PRIVATE)
        prefs.edit().putStringSet("trees", prefs.getStringSet("trees", emptySet()).orEmpty() + it.toString()).apply()
        scan(it)
    } }
    private val pickBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let {
        lifecycleScope.launch { try {
            incomingBackup.value?.close()
            incomingBackup.value = withContext(Dispatchers.IO) { contentResolver.openInputStream(it)?.use { input -> SnapshotBackup.readBundle(input, File(cacheDir, "backup-staging")) } ?: error("אין גישה לגיבוי") }
        } catch (error: Exception) { message.value = "הגיבוי לא יובא: ${UserErrors.describe(error)}. הנתונים הקיימים נשמרו" } }
    } }
    private val saveFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> uri?.let {
        lifecycleScope.launch { try {
            withContext(Dispatchers.IO) {
                val snapshot = repository.snapshot().let { s -> if (includeAnnotations) s else s.copy(annotations = emptyList(), operations = s.operations.filter { it.entity != SyncEntity.ANNOTATION }, conflicts = s.conflicts.filter { it.entity != SyncEntity.ANNOTATION }) }
                contentResolver.openOutputStream(it, "wt")?.use { output -> when (exportKind) {
                    "backup" -> AndroidBackupManager(this@MainActivity, repository).export(backupOptions, output)
                    "report" -> output.write(ReadingReport.html(snapshot,
                        uiFont = assets.open(FontCatalog.resolve(FontCatalog.defaultUiFont).assetPath).use { font -> font.readBytes() },
                        uiFontLicense = assets.open("fonts/licenses/heebo-OFL.txt").bufferedReader(Charsets.UTF_8).use { license -> license.readText() },
                    ).toByteArray(Charsets.UTF_8))
                    "notes-markdown" -> output.write(AnnotationExport.markdown(snapshot).toByteArray(Charsets.UTF_8))
                    "notes-html" -> output.write(AnnotationExport.html(snapshot).toByteArray(Charsets.UTF_8))
                } } ?: error("לא ניתן לכתוב לקובץ הנבחר")
            }
            message.value = "הקובץ נשמר בהצלחה"
        } catch (error: Exception) { message.value = "הייצוא נכשל: ${UserErrors.describe(error)}" } }
    } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge()
        drive = DriveSyncCoordinator(this, repository)
        setContent { NinaApp(this) }
        drive.onAppOpen()
        if (intent.action == Intent.ACTION_VIEW) intent.data?.let { importFile(it, true) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); if (intent.action == Intent.ACTION_VIEW) intent.data?.let { importFile(it, true) } }
    override fun onResume() { super.onResume(); if (::drive.isInitialized) drive.onAppOpen() }
    override fun onDestroy() { if (::drive.isInitialized) drive.close(); if (!restoring.value) dismissBackup(); super.onDestroy() }
    fun dismissBackup() { incomingBackup.value?.close(); incomingBackup.value = null }

    fun chooseFile() { relinkBookId = null; launchFilePicker() }
    fun chooseFileForBook(bookId: String) { relinkBookId = bookId; launchFilePicker() }
    private fun launchFilePicker() = pickFile.launch(arrayOf("application/epub+zip", "application/pdf", "text/plain", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
    fun chooseFolder() = pickTree.launch(null)
    fun chooseBackup() = pickBackup.launch(arrayOf("application/zip", "application/octet-stream"))
    fun export(kind: String) { exportKind = kind; saveFile.launch(when (kind) { "report" -> "reading-report.html"; "notes-html" -> "nina-notes.html"; "notes-markdown" -> "nina-notes.md"; else -> "nina-backup.zip" }) }
    private fun persist(uri: Uri) { runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.onFailure { message.value = "ההרשאה זמנית. ייתכן שיהיה צורך לבחור את הקובץ מחדש בפתיחה הבאה" } }

    fun importFile(uri: Uri, open: Boolean = false, targetBookId: String? = null) { lifecycleScope.launch { try {
        message.value = "קוראים את פרטי הספר…"
        val book = LibraryScanner(this@MainActivity, repository).importFile(uri, targetBookId = targetBookId)
        message.value = "${book.title} נוסף לספרייה"
        if (open) openBook(book)
    } catch (error: Exception) { message.value = "הקובץ לא נוסף: ${UserErrors.describe(error)}" } } }

    fun openBook(book: Book, locator: String? = null) { lifecycleScope.launch { try {
        val sources = repository.sources(book.id)
        val source = withContext(Dispatchers.IO) { sources.filter { it.available }.firstOrNull { source -> runCatching { contentResolver.openInputStream(Uri.parse(source.uri))?.use { } != null }.getOrDefault(false) } }
        if (source == null) {
            sources.forEach { repository.addSource(it.copy(available = false)) }
            message.value = "קובץ הספר אינו זמין. חברו את כרטיס הזיכרון או בחרו שוב את הקובץ; ההיסטוריה נשמרה"
            return@launch
        }
        val activity = when (book.format) { BookFormat.EPUB -> EpubReaderActivity::class.java; BookFormat.PDF -> PdfReaderActivity::class.java; else -> TextReaderActivity::class.java }
        val position = locator ?: repository.position(book.id)?.locator.orEmpty()
        startActivity(Intent(this@MainActivity, activity).putExtra("bookId", book.id).putExtra("uri", source.uri).putExtra("locator", position))
    } catch (error: Exception) { message.value = "פתיחת הספר נכשלה: ${UserErrors.describe(error)}" } } }

    fun scan(tree: Uri) {
        WorkManager.getInstance(this).enqueueUniqueWork("library-scan", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ScanWorker>().setInputData(workDataOf("tree" to tree.toString())).setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build())
        message.value = "סריקת התיקייה מתבצעת ברקע"
    }
    fun rescan() {
        val trees = getSharedPreferences("nina-folders", MODE_PRIVATE).getStringSet("trees", emptySet()).orEmpty()
        if (trees.isEmpty()) chooseFolder() else {
            val requests = trees.map { OneTimeWorkRequestBuilder<ScanWorker>().setInputData(workDataOf("tree" to it)).setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build() }
            WorkManager.getInstance(this).beginUniqueWork("library-scan", ExistingWorkPolicy.KEEP, requests).enqueue()
        }
    }
    fun cancelScan() = WorkManager.getInstance(this).cancelUniqueWork("library-scan")

    fun restore(replaceAll: Boolean) { if (restoring.value) return; val backup = incomingBackup.value ?: return
        restoring.value = true
        lifecycleScope.launch { try {
            withContext(Dispatchers.IO) {
                if (replaceAll) {
                    val point = File(filesDir, "recovery-before-restore.zip")
                    val current = repository.snapshot()
                    val bytes = java.io.ByteArrayOutputStream().also { SnapshotBackup.write(current, it) }.toByteArray()
                    require(filesDir.usableSpace > bytes.size + 4L * 1024 * 1024) { "אין מספיק מקום לנקודת שחזור. אפשר לבצע מיזוג" }
                    val temp = File(filesDir, "recovery-before-restore.tmp")
                    temp.outputStream().use { it.write(bytes); it.fd.sync() }
                    require(temp.renameTo(point)) { "יצירת נקודת השחזור נכשלה" }
                }
                AndroidBackupManager(this@MainActivity, repository).`import`(backup, replaceAll)
            }
            dismissBackup(); message.value = "הנתונים שוחזרו. בחרו שוב תיקיות אם קובצי הספרים אינם זמינים"
        } catch (error: Exception) { message.value = "השחזור לא בוצע: ${UserErrors.describe(error)}" }
        finally { restoring.value = false; if (isDestroyed) dismissBackup() } }
    }
}
