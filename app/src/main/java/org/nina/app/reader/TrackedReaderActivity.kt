package org.nina.app.reader

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.nina.app.NinaApplication
import org.nina.core.ActiveReadingTracker
import org.nina.core.AnnotationType
import org.nina.core.Book

abstract class TrackedReaderActivity : FragmentActivity() {
    protected val repository get() = (application as NinaApplication).repository
    protected lateinit var bookId: String
    protected var book: Book? = null
    protected var tracker: ActiveReadingTracker? = null
    protected var progression = 0.0
    protected var currentLocator = ""
    protected var initialLocator: String? = null
    protected lateinit var eink: EinkController
    private var receiverRegistered = false
    private var foreground = false
    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private data class Checkpoint(val locator: String, val progress: Double, val session: org.nina.core.ReadingSession?, val finalized: Boolean)
    private val checkpoints = Channel<Checkpoint>(Channel.UNLIMITED)
    private var pendingInteraction = false
    private var saveFailureReported = false
    private var readerReady = false
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            tracker?.setScreenOn(intent?.action != Intent.ACTION_SCREEN_OFF)
            persistCheckpoint()
        }
    }

    // Rebuild asynchronous navigators explicitly; default Fragment restoration has no Publication.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        bookId = intent.getStringExtra("bookId") ?: run { finish(); return }
        initialLocator = savedInstanceState?.getString("readerLocator") ?: intent.getStringExtra("locator")
        WindowCompat.setDecorFitsSystemWindows(window, true)
        val originalCallback = window.callback
        window.callback = object : Window.Callback by originalCallback {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean = handleReaderKeyEvent(event) || originalCallback.dispatchKeyEvent(event)
        }
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        eink = EinkController(window.decorView)
        getSharedPreferences("reader_inputs", MODE_PRIVATE).getString("eink_mode", null)?.let { eink.setMode(it) }
        saveScope.launch {
            for (checkpoint in checkpoints) runCatching {
                if (checkpoint.locator.isNotBlank()) repository.savePosition(bookId, checkpoint.locator, checkpoint.progress)
                checkpoint.session?.let { repository.saveSession(it, finalized = checkpoint.finalized) }
                if (checkpoint.finalized && checkpoint.session != null) org.nina.app.sync.DriveSyncWorker.schedule(applicationContext)
                saveFailureReported = false
            }.onFailure {
                Log.e("NinaReader", "Could not save reading checkpoint", it)
                if (!saveFailureReported) {
                    saveFailureReported = true
                    android.os.Handler(mainLooper).post { Toast.makeText(applicationContext, "שמירת המיקום או מפגש הקריאה נכשלה; יש לבדוק מקום פנוי במכשיר", Toast.LENGTH_LONG).show() }
                }
            }
        }
        ContextCompat.registerReceiver(this, screenReceiver,
            IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) },
            ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!returnFromNavigation()) { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
        lifecycleScope.launch {
            runCatching {
                book = repository.book(bookId)
                val stored = repository.position(bookId)
                if (initialLocator == null) initialLocator = stored?.locator
                progression = stored?.progression ?: 0.0
                tracker = ActiveReadingTracker(bookId, repository.deviceId, System.currentTimeMillis(),
                    progression, repository.settings.value.inactivityTimeoutMillis, SystemClock::elapsedRealtime)
                tracker?.setScreenOn((getSystemService(POWER_SERVICE) as PowerManager).isInteractive)
                tracker?.setForeground(foreground)
                val uri = intent.getStringExtra("uri") ?: repository.sources(bookId).firstOrNull { it.available }?.uri
                    ?: error("מקור הספר אינו זמין")
                openReader(uri)
                readerReady = true
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                if (!isFinishing && !isDestroyed) AlertDialog.Builder(this@TrackedReaderActivity).setTitle("לא ניתן לפתוח את הספר")
                    .setMessage(it.message ?: "המקור אינו זמין או אינו תקין")
                    .setPositiveButton("חזרה לספרייה") { _, _ -> finish() }.setOnCancelListener { finish() }.show()
            }
        }
        lifecycleScope.launch {
            while (true) { delay(30_000); persistCheckpoint() }
        }
    }

    protected abstract suspend fun openReader(uri: String)
    protected abstract fun turnPage(forward: Boolean)
    protected abstract fun showReaderMenu()
    protected open fun returnFromNavigation(): Boolean = false

    protected fun activity() { pendingInteraction = true; tracker?.activity(progression) }

    protected fun locationChanged(locator: String, progress: Double) {
        currentLocator = locator
        progression = progress.coerceIn(0.0, 1.0)
        if (pendingInteraction) { tracker?.activity(progression); pendingInteraction = false }
        persistCheckpoint()
    }

    protected fun persistCheckpoint(final: Boolean = false) {
        val locator = currentLocator
        val progress = progression
        val session = if (final) tracker?.finish(System.currentTimeMillis()) else tracker?.checkpoint(System.currentTimeMillis())
        if (session == null && locator.isBlank()) return
        checkpoints.trySend(Checkpoint(locator, progress, session, final))
    }

    protected fun rightAdvances() = book?.turnRightAdvances ?: repository.settings.value.turnRightAdvances

    private fun handleReaderKeyEvent(event: KeyEvent): Boolean {
        if (!readerReady) return false
        val defaultAction = when (event.keyCode) {
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN -> true
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_VOLUME_UP -> false
            KeyEvent.KEYCODE_DPAD_RIGHT -> rightAdvances()
            KeyEvent.KEYCODE_DPAD_LEFT -> !rightAdvances()
            else -> return false
        }
        val action = getSharedPreferences("reader_inputs", MODE_PRIVATE).getString("key_${event.keyCode}", if (defaultAction) "forward" else "backward")
        if (event.action == KeyEvent.ACTION_DOWN) { activity(); when (action) { "menu" -> showReaderMenu(); "forward" -> turnPage(true); "backward" -> turnPage(false) } }
        return true
    }

    protected fun tapAt(x: Float, width: Int) {
        activity()
        val edge = getSharedPreferences("reader_inputs", MODE_PRIVATE).getInt("edge_percent", 25) / 100f
        when {
            x < width * edge -> turnPage(!rightAdvances())
            x > width * (1 - edge) -> turnPage(rightAdvances())
            else -> showReaderMenu()
        }
    }

    protected fun inputSettings() {
        val names = arrayOf("Page Down", "Page Up", "Volume Down", "Volume Up", "חץ ימינה", "חץ שמאלה", "רוחב אזור הקשה", "כיוון הקשה וכפתורי חצים", "מצב רענון E Ink", "רענון מלא אוטומטי")
        val codes = intArrayOf(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT)
        val preferences = getSharedPreferences("reader_inputs", MODE_PRIVATE)
        AlertDialog.Builder(this).setTitle("כפתורים ואזורי הקשה").setItems(names) { _, index -> when {
            index < codes.size -> AlertDialog.Builder(this).setTitle(names[index]).setItems(arrayOf("קדימה", "אחורה", "תפריט", "ללא פעולה")) { _, action ->
                preferences.edit().putString("key_${codes[index]}", listOf("forward", "backward", "menu", "none")[action]).apply()
            }.show()
            index == codes.size -> askText("רוחב אזור צד באחוזים (10 עד 40)") { value -> value.toIntOrNull()?.let { preferences.edit().putInt("edge_percent", it.coerceIn(10, 40)).apply() } }
            index == 7 -> AlertDialog.Builder(this).setItems(arrayOf("הקשה ימינה מקדמת", "הקשה שמאלה מקדמת", "לפי ההגדרה הכללית")) { _, action ->
                lifecycleScope.launch {
                    val old = repository.book(bookId) ?: book ?: return@launch
                    book = old.copy(turnRightAdvances = when (action) { 0 -> true; 1 -> false; else -> null })
                    repository.updateBook(book!!)
                }
            }.show()
            index == 8 -> {
                val modes = eink.supportedModes
                if (modes.isEmpty()) toast("Onyx SDK אינו זמין; תצוגת Android תקנית פעילה")
                else AlertDialog.Builder(this).setTitle("מצב רענון").setItems(modes.toTypedArray()) { _, selected ->
                    if (eink.setMode(modes[selected])) preferences.edit().putString("eink_mode", modes[selected]).apply()
                    else toast("המכשיר לא אישר שינוי מצב רענון")
                }.show()
            }
            else -> askText("רענון מלא כל N עמודים (0 לכיבוי, עד 100)") { value -> value.toIntOrNull()?.let { interval ->
                lifecycleScope.launch { repository.updateSettings(repository.settings.value.copy(refreshEveryPages = interval.coerceIn(0, 100))) }
            } }
        } }.show()
    }

    protected fun saveAnnotation(type: AnnotationType, quote: String = "", note: String = "", locator: String = currentLocator,
        after: (() -> Unit)? = null) {
        activity()
        lifecycleScope.launch {
            runCatching { repository.addAnnotation(bookId, type, quote, note, locator) }
                .onSuccess { toast("נשמר במחברת"); after?.invoke() }
                .onFailure { showError(it) }
        }
    }

    protected fun askText(title: String, action: (String) -> Unit) {
        val field = EditText(this).apply { setPadding(24, 16, 24, 16); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        AlertDialog.Builder(this).setTitle(title).setView(field)
            .setPositiveButton("אישור") { _, _ -> action(field.text.toString()) }.setNegativeButton("ביטול", null).show()
    }

    protected fun copyText(text: String) {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("נינה", text))
        toast("הטקסט הועתק")
    }

    protected fun shareText(text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
        runCatching { startActivity(Intent.createChooser(intent, "שיתוף הטקסט")) }.onFailure { showError(it) }
    }

    protected fun externalTextAction(text: String) {
        val query = Intent(Intent.ACTION_PROCESS_TEXT).apply { type = "text/plain"; putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true) }
        val handlers = packageManager.queryIntentActivities(query, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.exported && it.activityInfo.packageName != packageName }
        if (handlers.isEmpty()) { toast("לא נמצאה אפליקציה לעיבוד טקסט; אפשר להעתיק או לשתף את הבחירה"); return }
        AlertDialog.Builder(this).setTitle("פתיחה באפליקציה").setItems(handlers.map { it.loadLabel(packageManager).toString() }.toTypedArray()) { _, index ->
            val handler = handlers[index].activityInfo
            persistCheckpoint()
            runCatching { startActivity(Intent(query).apply {
                component = ComponentName(handler.packageName, handler.name)
                putExtra(Intent.EXTRA_PROCESS_TEXT, text)
            }) }.onFailure { showError(it) }
        }.show()
    }

    protected fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    protected fun showError(error: Throwable) { if (error is kotlinx.coroutines.CancellationException) throw error
        if (!isFinishing && !isDestroyed) AlertDialog.Builder(this).setTitle("לא ניתן להשלים את הפעולה")
        .setMessage(org.nina.app.UserErrors.describe(error)).setPositiveButton("סגירה", null).show() }

    override fun onResume() { super.onResume(); foreground = true; tracker?.setForeground(true) }
    override fun onPause() { tracker?.setForeground(false); foreground = false; persistCheckpoint(); super.onPause() }
    override fun onSaveInstanceState(outState: Bundle) { outState.putString("readerLocator", currentLocator.ifBlank { initialLocator }); persistCheckpoint(); super.onSaveInstanceState(outState) }
    override fun onDestroy() { if (receiverRegistered) unregisterReceiver(screenReceiver); persistCheckpoint(final = true); checkpoints.close(); super.onDestroy() }
}
