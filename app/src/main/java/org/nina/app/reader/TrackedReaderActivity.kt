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
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import android.widget.LinearLayout
import android.text.TextUtils
import kotlin.math.roundToInt
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.automirrored.outlined.Undo
import org.nina.core.Annotation
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.activity.ComponentDialog
import android.widget.FrameLayout
import android.view.WindowManager
import android.graphics.drawable.ColorDrawable
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.nina.app.NinaApplication
import org.nina.app.fonts.FontCatalog
import org.nina.core.ActiveReadingTracker
import org.nina.core.AnnotationType
import org.nina.core.Book

abstract class TrackedReaderActivity : FragmentActivity() {
    protected val repository get() = (application as NinaApplication).repository
    protected lateinit var bookId: String
    protected var book: Book? = null
    protected var tracker: ActiveReadingTracker? = null
    protected var progression = 0.0
    protected var currentLocator by mutableStateOf("")
    protected var readingContext by mutableStateOf<String?>(null)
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
    private var readingStatusPosition: TextView? = null
    private var readingStatusContext: TextView? = null
    private val readerKeysDown = mutableSetOf<Int>()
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
            override fun dispatchKeyEvent(event: KeyEvent): Boolean = when (interceptReaderKeyEvent(event)) {
                true -> true
                false -> originalCallback.dispatchKeyEvent(event)
                null -> handleReaderKeyEvent(event) || originalCallback.dispatchKeyEvent(event)
            }
        }
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.WHITE))
        if (android.os.Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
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

    /** Reserve a small strip below the page so reading information never covers content. */
    protected fun setReaderContent(content: View) {
        fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
        fun label() = TextView(this).apply {
            typeface = FontCatalog.androidTypeface(this@TrackedReaderActivity, FontCatalog.defaultUiFont)
            textSize = 12f
            setTextColor(android.graphics.Color.rgb(80, 80, 80))
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }
        readingStatusContext = label()
        readingStatusPosition = label().apply { textDirection = View.TEXT_DIRECTION_LTR }
        val status = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            minimumHeight = dp(28)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(4))
            setBackgroundColor(android.graphics.Color.WHITE)
            addView(readingStatusContext, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(readingStatusPosition, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(16) })
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(android.graphics.Color.WHITE)
            // Text never sits under a camera cutout; the band beside it stays paper white.
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
                view.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom)
                insets
            }
            addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(View(this@TrackedReaderActivity).apply { setBackgroundColor(android.graphics.Color.rgb(146, 146, 146)) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
            addView(status, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        })
        updateReadingStatus()
    }

    protected fun updateReadingStatus(position: String = "${(progression * 100).roundToInt()}%", chapter: String? = null) {
        readingStatusPosition?.let { label ->
            if (label.text.toString() != position) label.text = position
            label.contentDescription = "מיקום הקריאה: $position"
        }
        readingContext = chapter?.takeIf { it.isNotBlank() }
        val context = chapter?.takeIf { it.isNotBlank() } ?: book?.title.orEmpty()
        readingStatusContext?.let { label ->
            if (label.text.toString() != context) label.text = context
            label.contentDescription = if (chapter.isNullOrBlank()) "הספר: $context" else "פרק: $context"
        }
    }
    protected abstract fun turnPage(forward: Boolean)
    protected abstract fun showReaderMenu()
    protected abstract fun openSavedLocator(locator: String)
    protected open fun returnFromNavigation(): Boolean = false
    /** null uses reading bindings; false lets a temporary editor receive ordinary key input. */
    protected open fun interceptReaderKeyEvent(event: KeyEvent): Boolean? = null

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
        val activate = when (event.action) {
            KeyEvent.ACTION_DOWN -> { readerKeysDown.add(event.keyCode); true }
            // Android may consume the first directional key down when leaving touch mode.
            KeyEvent.ACTION_UP -> !readerKeysDown.remove(event.keyCode) && !event.isCanceled
            else -> false
        }
        if (activate) { activity(); when (action) { "menu" -> showReaderMenu(); "forward" -> turnPage(true); "backward" -> turnPage(false) } }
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
        val preferences = getSharedPreferences("reader_inputs", MODE_PRIVATE)
        showReaderSheet("בקרי הקריאה", "הקשה, כפתורים ורענון המסך") {
            val settings by repository.settings.collectAsStateWithLifecycle()
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                org.nina.app.ui.ReaderInputSettingsContent(preferences, settings, eink.supportedModes,
                    onSettingsChange = { next -> lifecycleScope.launch { repository.updateSettings(next) } },
                    onEinkMode = eink::setMode)
            }
            HorizontalDivider()
            ReaderAction("כיוון הדפדוף בספר הזה", Icons.Outlined.SwapHoriz, {
                showReaderChoices("כיוון הדפדוף בספר הזה",
                    listOf("שמאל לעמוד הבא", "ימין לעמוד הבא", "לפי ההגדרה הכללית"),
                    when (book?.turnRightAdvances) { false -> 0; true -> 1; null -> 2 }) { choice ->
                    lifecycleScope.launch {
                        val old = repository.book(bookId) ?: book ?: return@launch
                        book = old.copy(turnRightAdvances = when (choice) { 0 -> false; 1 -> true; else -> null })
                        repository.updateBook(book!!)
                    }
                }
            }, subtitle = "חל על הספר הנוכחי בלבד")
            ReaderAction("רענון המסך", Icons.Outlined.Refresh, {
                if (!eink.fullRefresh()) toast("בוצע רענון Android; רענון חומרת BOOX אינו זמין")
            }, subtitle = "ניקוי שאריות של העמוד הקודם")
        }
    }

    private class ReaderPanel(
        val title: String,
        val subtitle: String,
        val footer: (@Composable (() -> Unit) -> Unit)?,
        val navigation: (@Composable (() -> Unit) -> Unit)?,
        val topBar: (@Composable (() -> Unit) -> Unit)?,
        val content: @Composable ColumnScope.(() -> Unit) -> Unit,
        val scroll: ScrollState = ScrollState(0),
    )
    private val readerPanels = mutableStateListOf<ReaderPanel>()
    private var readerDialog: ComponentDialog? = null
    private var readerSheetClosed: (() -> Unit)? = null

    /**
     * One full-window layer holds every reader panel. The root menu adds a top bar and leaves
     * the page undimmed, so location previews stay readable; nested panels dim it lightly.
     */
    protected fun showReaderSheet(title: String, subtitle: String = "",
        footer: (@Composable (() -> Unit) -> Unit)? = null,
        navigation: (@Composable (() -> Unit) -> Unit)? = null,
        topBar: (@Composable (() -> Unit) -> Unit)? = null,
        onClosed: (() -> Unit)? = null,
        content: @Composable ColumnScope.(() -> Unit) -> Unit) {
        if (isFinishing || isDestroyed) return
        val panel = ReaderPanel(title, subtitle, footer, navigation, topBar, content)
        if (readerDialog?.isShowing == true) {
            // An explicit menu request (for example a hardware key) returns to the root.
            if (topBar != null) readerPanels.clear()
            readerPanels.add(panel)
            return
        }
        readerPanels.clear()
        readerPanels.add(panel)
        readerSheetClosed = onClosed
        val dialog = ComponentDialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE); setCanceledOnTouchOutside(true) }
        readerDialog = dialog
        val sheet = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@TrackedReaderActivity)
            setViewTreeSavedStateRegistryOwner(this@TrackedReaderActivity)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                org.nina.app.ui.NinaTheme {
                    readerPanels.lastOrNull()?.let { current ->
                        key(current) {
                            val root = current.topBar != null
                            Box(Modifier.fillMaxSize()) {
                                Box(Modifier.fillMaxSize()
                                    .background(if (root) Color.Transparent else Color.Black.copy(alpha = .2f))
                                    .pointerInput(Unit) { detectTapGestures(onTap = { dialog.dismiss() }) }
                                    .then(if (root) Modifier.semantics {
                                        contentDescription = "סגירה וחזרה לקריאה"
                                        role = Role.Button
                                        onClick { dialog.dismiss(); true }
                                    } else Modifier))
                                if (root) Box(Modifier.align(Alignment.TopCenter)) { current.topBar!!.invoke(dialog::dismiss) }
                                Box(Modifier.align(Alignment.BottomCenter).widthIn(max = 720.dp).fillMaxWidth()) {
                                    ReaderSheetContent(current.title, current.subtitle, dialog::dismiss,
                                        current.footer, current.navigation,
                                        onBack = if (readerPanels.size > 1) ::backReaderSheet else null,
                                        showHeader = !root,
                                        scrollState = current.scroll,
                                        maxHeight = (readerPanelHeight(current) / resources.displayMetrics.density).dp,
                                        content = current.content)
                                }
                            }
                        }
                    }
                }
            }
        }
        // The full-window layer has its final geometry before it is attached, so no frame
        // ever paints the panel away from the bottom edge.
        val container = FrameLayout(this).apply {
            id = com.google.android.material.R.id.design_bottom_sheet
            addView(sheet, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        dialog.setContentView(container)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            // The layer spans the whole display; Compose applies cutout and keyboard insets itself.
            WindowCompat.setDecorFitsSystemWindows(this, false)
            attributes = attributes.apply {
                if (android.os.Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                width = WindowManager.LayoutParams.MATCH_PARENT
                height = WindowManager.LayoutParams.MATCH_PARENT
                windowAnimations = 0
            }
        }
        dialog.setOnDismissListener {
            if (readerDialog === dialog) {
                readerDialog = null; readerPanels.clear()
                readerSheetClosed?.also { readerSheetClosed = null }?.invoke()
            }
        }
        dialog.show()
        dialog.window?.let { window ->
            WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        // Register after the dialog attaches its own Back handler so internal pages take priority.
        dialog.onBackPressedDispatcher.addCallback(dialog, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = backReaderSheet()
        })
    }

    private fun readerPanelHeight(panel: ReaderPanel): Int {
        val metrics = resources.displayMetrics
        val configuration = resources.configuration
        val shortScreen = configuration.screenHeightDp < 500
        val largeText = configuration.fontScale >= 1.5f
        val fraction = if (shortScreen || largeText) .88f else .78f
        val desiredDp = when {
            panel.topBar == null -> 560
            largeText -> 520
            else -> 420
        }
        val desired = desiredDp * metrics.density * configuration.fontScale.coerceIn(1f, 1.35f)
        return minOf(metrics.heightPixels * fraction, desired).toInt().coerceAtLeast(1)
    }

    protected fun backReaderSheet() {
        if (readerPanels.size > 1) readerPanels.removeAt(readerPanels.lastIndex)
        else readerDialog?.dismiss()
    }

    protected fun showReaderChoices(title: String, choices: List<String>, selected: Int = -1, onChoice: (Int) -> Unit) {
        val readingFonts = title == "גופן הקריאה" && choices == FontCatalog.choices.map { it.label }
        val currentSelection = if (readingFonts) FontCatalog.choices.indexOfFirst {
            it.id == FontCatalog.resolve(repository.settings.value.fontFamily).id
        } else selected
        showReaderSheet(title) {
            ReaderChoiceList(choices, currentSelection, onChoice = { index -> onChoice(index); backReaderSheet() },
                fontFamily = if (readingFonts) { { index -> FontCatalog.composeFamily(FontCatalog.choices[index].id) } } else null)
        }
    }

    protected fun showReaderSlider(title: String, initial: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0,
        format: (Float) -> String = { it.toInt().toString() }, onApply: (Float) -> Unit) {
        // Opening an editor must not clamp an already-stored reading preference.
        var value by mutableFloatStateOf(initial)
        val editorRange = minOf(range.start, initial)..maxOf(range.endInclusive, initial)
        showReaderSheet(title, footer = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = ::backReaderSheet, modifier = Modifier.heightIn(min = 48.dp)) { Text("ביטול") }
                TextButton(onClick = { onApply(value); backReaderSheet() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("החלה") }
            }
        }) {
            ReaderValueControl(title, value, editorRange, steps, format) { value = it }
        }
    }

    /** Location changes made from the open menu are undone together with one "return" step. */
    protected var hasReturnPoint by mutableStateOf(false)

    /**
     * Every format shares one hierarchy: book-level actions in the top bar, then the location,
     * one row of quick adjustments and the destinations that open their own panels.
     */
    protected fun showReaderMenuSheet(onSearch: () -> Unit,
        location: @Composable (dismiss: () -> Unit, returnAction: @Composable () -> Unit) -> Unit,
        quick: @Composable () -> Unit,
        tools: (dismiss: () -> Unit) -> List<ReaderTool>) {
        showReaderSheet(book?.title.orEmpty(), topBar = { dismiss ->
            ReaderTopBar(book?.title.orEmpty(), readingContext, onLibrary = { dismiss(); finish() }) {
                IconButton(onClick = { dismiss(); onSearch() }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.Search, "חיפוש בספר", Modifier.size(24.dp))
                }
                BookmarkToggle()
            }
        }, navigation = { dismiss -> location(dismiss) { ReturnAction(dismiss) } }) { dismiss ->
            HorizontalDivider(Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            quick()
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ReaderActionBar(tools(dismiss))
        }
    }

    @Composable
    private fun ReturnAction(dismiss: () -> Unit) {
        if (!hasReturnPoint) return
        TextButton(onClick = { dismiss(); activity(); returnFromNavigation() },
            modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Icon(Icons.AutoMirrored.Outlined.Undo, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("חזרה למיקום הקודם", style = MaterialTheme.typography.labelLarge)
        }
    }

    /** Whether a saved locator points at the passage now on screen. */
    protected open fun sameLocation(saved: String, current: String): Boolean = saved == current

    /** A short human location for a saved locator, such as a page or a percentage. */
    protected open fun locationLabel(locator: String): String? = null

    /** Redraw saved highlights after an annotation is added or removed. */
    protected open fun annotationsChanged() {}

    @Composable
    private fun BookmarkToggle() {
        val snapshot by repository.state.collectAsStateWithLifecycle()
        val locator = currentLocator
        val here = snapshot.annotations.firstOrNull {
            it.bookId == bookId && !it.deleted && it.type == AnnotationType.BOOKMARK && it.locator.isNotBlank() && sameLocation(it.locator, locator)
        }
        IconButton(onClick = {
            if (here != null) removeAnnotation(here, "הסימנייה הוסרה") else saveAnnotation(AnnotationType.BOOKMARK, message = "נוספה סימנייה")
        }, enabled = locator.isNotBlank(), modifier = Modifier.size(48.dp).semantics {
            stateDescription = if (here != null) "העמוד מסומן" else "העמוד אינו מסומן"
        }) {
            Icon(if (here != null) Icons.Filled.Bookmark else Icons.Outlined.BookmarkAdd,
                if (here != null) "הסרת הסימנייה" else "הוספת סימנייה", Modifier.size(24.dp))
        }
    }

    protected fun readerTools(onContents: (() -> Unit)?, displayLabel: String, onDisplay: () -> Unit,
        displayIcon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Outlined.TextFields,
        extra: ReaderTool? = null) = buildList {
        if (onContents != null) add(ReaderTool("תוכן עניינים", Icons.AutoMirrored.Outlined.FormatListBulleted, onContents))
        add(ReaderTool("הערות וסימניות", Icons.Outlined.Bookmarks, ::savedMarks))
        extra?.let(::add)
        add(ReaderTool(displayLabel, displayIcon, onDisplay, description = "אפשרויות תצוגה"))
        add(ReaderTool("בקרי הקריאה", Icons.Outlined.TouchApp, ::inputSettings))
    }

    protected fun showContentsPanel(entries: List<ReaderContentsEntry>, current: Int, onSelect: (Int) -> Unit) {
        showReaderSheet("תוכן עניינים") { dismiss ->
            ReaderContentsList(entries, current) { index -> dismiss(); activity(); onSelect(index) }
        }
    }

    private fun savedMarks() {
        showReaderSheet("הערות וסימניות", book?.title.orEmpty()) { dismiss ->
            val snapshot by repository.state.collectAsStateWithLifecycle()
            var type by remember { mutableStateOf<AnnotationType?>(null) }
            val saved = snapshot.annotations.filter { it.bookId == bookId && !it.deleted }.sortedByDescending { it.updatedAt }
            val annotations = saved.filter { type == null || it.type == type }
            if (saved.isNotEmpty()) {
                val filters = listOf(null to "הכול", AnnotationType.BOOKMARK to "סימניות", AnnotationType.HIGHLIGHT to "הדגשות", AnnotationType.NOTE to "הערות")
                ReaderSegments(filters.map { it.second }, filters.indexOfFirst { it.first == type }, { type = filters[it].first },
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            if (annotations.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (saved.isEmpty()) "עדיין לא נשמר דבר מהספר" else "אין פריטים מהסוג הזה", style = MaterialTheme.typography.titleMedium)
                    Text(if (saved.isEmpty()) "סמנו את העמוד בסמל הסימנייה שבראש התפריט, או בחרו טקסט כדי להדגיש ולכתוב הערה"
                        else "בחרו סוג אחר כדי לראות את מה שכבר שמרתם", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (saved.isEmpty() && currentLocator.isNotBlank()) OutlinedButton(onClick = {
                        saveAnnotation(AnnotationType.BOOKMARK, message = "נוספה סימנייה")
                    }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Outlined.BookmarkAdd, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp)); Text("סימון העמוד הנוכחי")
                    }
                }
            }
            annotations.forEachIndexed { index, item ->
                val label = when (item.type) {
                    AnnotationType.BOOKMARK -> "סימנייה"
                    AnnotationType.HIGHLIGHT -> "הדגשה"
                    AnnotationType.NOTE -> "הערה"
                }
                val quote = item.quote.takeIf { it.isNotBlank() }?.let { "\"$it\"" }.orEmpty()
                val preview = listOf(item.note, quote).filter { it.isNotBlank() }.joinToString("\n").take(240)
                val whenSaved = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                    .format(java.util.Date(item.updatedAt))
                val warning = if (item.contentVersion != book?.contentVersion) "תוכן המקור השתנה; יש לבדוק את המיקום" else ""
                val place = locationLabel(item.locator)
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                ReaderAction(label, when (item.type) {
                    AnnotationType.BOOKMARK -> Icons.Outlined.BookmarkBorder
                    AnnotationType.HIGHLIGHT -> Icons.Outlined.BorderColor
                    AnnotationType.NOTE -> Icons.Outlined.EditNote
                }, { dismiss(); openSavedLocator(item.locator) },
                    subtitle = listOf(preview, listOfNotNull(place, whenSaved).joinToString(" · "), warning).filter { it.isNotBlank() }.joinToString("\n"),
                    enabled = item.locator.isNotBlank(), trailing = {
                        IconButton(onClick = { confirmRemoval(item, label) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Outlined.DeleteOutline, "מחיקת ה$label", Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    })
            }
        }
    }

    private fun confirmRemoval(item: Annotation, label: String) {
        if (item.type == AnnotationType.BOOKMARK) { removeAnnotation(item, "הסימנייה הוסרה"); return }
        val dialog = AlertDialog.Builder(this).setCustomTitle(readerDialogTitle("למחוק את ה$label?"))
            .setMessage("המחיקה נשמרת גם ביומן הסנכרון. קובץ הספר אינו משתנה")
            .setPositiveButton("מחיקה") { _, _ -> removeAnnotation(item, "ה$label נמחקה") }
            .setNegativeButton("ביטול", null).create()
        dialog.show()
        styleReaderDialog(dialog)
    }

    protected fun removeAnnotation(item: Annotation, message: String) {
        activity()
        lifecycleScope.launch {
            runCatching { repository.updateAnnotation(item.copy(deleted = true)) }
                .onSuccess { toast(message); annotationsChanged() }
                .onFailure { showError(it) }
        }
    }

    protected fun saveAnnotation(type: AnnotationType, quote: String = "", note: String = "", locator: String = currentLocator,
        message: String = "נשמר במחברת", after: (() -> Unit)? = null) {
        activity()
        lifecycleScope.launch {
            runCatching { repository.addAnnotation(bookId, type, quote, note, locator) }
                .onSuccess { toast(message); after?.invoke() ?: annotationsChanged() }
                .onFailure { showError(it) }
        }
    }

    protected fun askText(title: String, action: (String) -> Unit) =
        textDialog(title, title.contains("חיפוש"), null) { text, _ -> action(text) }

    /** Search shares the styled entry dialog; the optional mark toggle is a labeled 48 dp checkbox. */
    protected fun askSearch(title: String, offerMarks: Boolean, action: (String, Boolean) -> Unit) =
        textDialog(title, true, if (offerMarks) "התעלמות מניקוד וטעמים" else null, action)

    private fun textDialog(title: String, searching: Boolean, option: String?, action: (String, Boolean) -> Unit) {
        val field = EditText(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            typeface = FontCatalog.androidTypeface(this@TrackedReaderActivity, FontCatalog.defaultUiFont)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(org.nina.app.ui.Ink.toArgb())
            setHintTextColor(org.nina.app.ui.Quiet.toArgb())
            hint = if (searching) "מילה או משפט לחיפוש" else "כתבו כאן את ההערה"
            contentDescription = if (searching) "טקסט לחיפוש" else title
            inputType = android.text.InputType.TYPE_CLASS_TEXT or if (searching) 0 else android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setSingleLine(searching)
            if (!searching) { minLines = 3; maxLines = 6 }
            imeOptions = if (searching) android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH else android.view.inputmethod.EditorInfo.IME_ACTION_NONE
            gravity = Gravity.START or Gravity.TOP
            setPadding(readerDp(16), readerDp(14), readerDp(16), readerDp(14))
            minimumHeight = readerDp(56)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(org.nina.app.ui.Paper.toArgb())
                cornerRadius = readerDp(12).toFloat()
                setStroke(readerDp(1), org.nina.app.ui.Rule.toArgb())
            }
        }
        val toggle = option?.let { label -> android.widget.CheckBox(this).apply {
            text = label
            isChecked = true
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            typeface = FontCatalog.androidTypeface(this@TrackedReaderActivity, FontCatalog.defaultUiFont)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(org.nina.app.ui.Ink.toArgb())
            buttonTintList = android.content.res.ColorStateList.valueOf(org.nina.app.ui.Ink.toArgb())
            minimumHeight = readerDp(48)
        } }
        val fieldContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(readerDp(20), readerDp(4), readerDp(20), readerDp(12))
            addView(field)
            toggle?.let { addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = readerDp(8) }) }
        }
        val dialog = AlertDialog.Builder(this).setCustomTitle(readerDialogTitle(title))
            .setView(fieldContainer)
            .setPositiveButton(if (searching) "חיפוש" else "שמירת ההערה", null)
            .setNegativeButton("ביטול", null).create()
        dialog.show()
        styleReaderDialog(dialog)
        val submit = {
            val text = field.text.toString()
            if (!searching || text.isNotBlank()) { dialog.dismiss(); action(if (searching) text.trim() else text, toggle?.isChecked ?: true) }
        }
        val confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        confirm.setOnClickListener { submit() }
        if (searching) {
            confirm.isEnabled = false
            confirm.alpha = .38f
            field.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {
                    confirm.isEnabled = !text.isNullOrBlank()
                    confirm.alpha = if (confirm.isEnabled) 1f else .38f
                }
                override fun afterTextChanged(text: android.text.Editable?) {}
            })
            field.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) { submit(); true } else false
            }
        }
        field.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    /** Configure both the popup and each recycled row before their first draw. */
    protected fun showRtlListDialog(title: String, labels: List<String>, onChoice: (Int) -> Unit) {
        val face = FontCatalog.androidTypeface(this, FontCatalog.defaultUiFont)
        val adapter = object : android.widget.ArrayAdapter<String>(this, android.R.layout.select_dialog_item, labels) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                super.getView(position, convertView, parent).apply {
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    minimumHeight = readerDp(64)
                    setPaddingRelative(readerDp(20), readerDp(14), readerDp(20), readerDp(14))
                    (this as? TextView)?.apply {
                        typeface = face
                        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17f)
                        setTextColor(org.nina.app.ui.Ink.toArgb())
                        setSingleLine(false)
                        maxLines = Int.MAX_VALUE
                        ellipsize = null
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    }
                }
        }
        val dialog = AlertDialog.Builder(this).setCustomTitle(readerDialogTitle(title))
            .setAdapter(adapter) { _, index -> onChoice(index) }.setNegativeButton("חזרה לקריאה", null).create()
        dialog.window?.decorView?.layoutDirection = View.LAYOUT_DIRECTION_RTL
        dialog.create()
        dialog.listView.apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            textDirection = View.TEXT_DIRECTION_RTL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            divider = android.graphics.drawable.ColorDrawable(org.nina.app.ui.Rule.toArgb())
            dividerHeight = readerDp(1)
        }
        dialog.show()
        styleReaderDialog(dialog)
    }

    private fun readerDp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun readerDialogTitle(title: String) = TextView(this).apply {
        text = title
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        gravity = Gravity.START
        typeface = FontCatalog.androidTypeface(this@TrackedReaderActivity, FontCatalog.defaultUiFont, 600)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20f)
        setTextColor(org.nina.app.ui.Ink.toArgb())
        setPadding(readerDp(20), readerDp(20), readerDp(20), readerDp(16))
        isAccessibilityHeading = true
    }

    protected fun styleReaderDialog(dialog: AlertDialog) {
        dialog.window?.apply {
            decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
                setColor(org.nina.app.ui.Paper.toArgb())
                cornerRadius = readerDp(16).toFloat()
            })
            setDimAmount(.2f)
            setLayout(minOf(resources.displayMetrics.widthPixels - readerDp(32), readerDp(640)), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val face = FontCatalog.androidTypeface(this, FontCatalog.defaultUiFont, 500)
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { button ->
            dialog.getButton(button)?.apply {
                typeface = face
                minimumHeight = readerDp(48)
                isAllCaps = false
                setTextColor(org.nina.app.ui.Ink.toArgb())
            }
        }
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
    override fun onPause() { readerKeysDown.clear(); tracker?.setForeground(false); foreground = false; persistCheckpoint(); super.onPause() }
    override fun onSaveInstanceState(outState: Bundle) { outState.putString("readerLocator", currentLocator.ifBlank { initialLocator }); persistCheckpoint(); super.onSaveInstanceState(outState) }
    override fun onDestroy() { readerDialog?.dismiss(); if (receiverRegistered) unregisterReceiver(screenReceiver); persistCheckpoint(final = true); checkpoints.close(); super.onDestroy() }
}
