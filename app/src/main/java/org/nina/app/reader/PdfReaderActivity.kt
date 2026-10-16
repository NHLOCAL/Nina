package org.nina.app.reader

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.roundToInt
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.nina.core.AnnotationType
import org.nina.app.ui.NinaSlider
import org.nina.app.ui.NinaTheme

class PdfReaderActivity : TrackedReaderActivity() {
    private lateinit var engine: PdfiumEngine
    private lateinit var pageView: PdfPageView
    private var page = 0
    private var autoCrop = false
    private var renderJob: Job? = null
    private var searchJob: Job? = null
    private val history = ArrayDeque<String>()
    private var annotations: List<org.nina.core.Annotation> = emptyList()
    private var pendingHit: PdfSearchHit? = null
    private var selectedFit by mutableStateOf<String?>("page")
    private var appearance by mutableStateOf(PdfAppearance())
    private lateinit var cropToolbar: ComposeView
    private var cropDraftState by mutableStateOf<RectF?>(null)
    private var detectingCrop by mutableStateOf(false)
    private var draftAutoCrop = false
    private var cropSession = 0L
    private var cropRevision = 0L
    private var autoRequest = 0L
    private var renderGeneration = 0L
    private var autoCropJob: Job? = null
    private var restoredCropEditor: CropEditorState? = null

    private data class CropEditorState(val draft: RectF, val automatic: Boolean)

    override fun onCreate(savedInstanceState: Bundle?) {
        savedInstanceState?.getFloatArray("pdfCropDraft")?.takeIf { it.size == 4 }?.let { values ->
            if (values.all(Float::isFinite)) restoredCropEditor = CropEditorState(
                RectF(values[0], values[1], values[2], values[3]), savedInstanceState.getBoolean("pdfCropDraftAuto"))
        }
        super.onCreate(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val state = cropDraftState?.let { CropEditorState(it, draftAutoCrop) } ?: restoredCropEditor
        state?.let {
            outState.putFloatArray("pdfCropDraft", floatArrayOf(it.draft.left, it.draft.top, it.draft.right, it.draft.bottom))
            outState.putBoolean("pdfCropDraftAuto", it.automatic)
        }
        super.onSaveInstanceState(outState)
    }

    private data class PdfAppearance(val rotation: Int = 0, val contrast: Float = 1f,
        val croppedPercent: Int = 0, val automaticCrop: Boolean = false)

    private fun refreshAppearance() {
        appearance = PdfAppearance(pageView.rotation, pageView.contrast,
            ((1f - pageView.crop.width() * pageView.crop.height()) * 100).roundToInt(), autoCrop)
    }

    override suspend fun openReader(uri: String) {
        engine = PdfiumEngine(this)
        pageView = PdfPageView(this).apply {
            onTap = { tapAt(it, width) }
            onSelection = { start, end -> selectText(start, end) }
            onViewChanged = {
                selectedFit = if (zoom == 1f && panX == 0f && panY == 0f) "page" else null
                activity(); saveViewPosition(); renderCurrentPage()
            }
            onCropDraftChanged = { next ->
                invalidateAutoCropDraft()
                draftAutoCrop = false
                cropDraftState = next
                activity()
            }
            contrast = repository.settings.value.contrast.coerceIn(0.5f, 2.5f)
        }
        cropToolbar = ComposeView(this).apply {
            visibility = View.GONE
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NinaTheme {
                    cropDraftState?.let { draft ->
                        PdfCropToolbar(draft, pageView.rotation, detectingCrop,
                            onApply = ::applyCropEditor, onCancel = ::cancelCropEditor,
                            onReset = ::resetCropDraft, onAuto = ::detectCropDraft,
                            onNudge = pageView::nudgeCropHandle)
                    }
                }
            }
        }
        setReaderContent(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(pageView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(cropToolbar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        })
        engine.open(uri)
        annotations = repository.snapshot().annotations.filter { it.bookId == bookId && !it.deleted && it.contentVersion == book?.contentVersion }
        restoreView(initialLocator)
        pageView.post { renderCurrentPage() }
    }

    private fun restoreView(raw: String?) {
        val state = raw?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        page = state.optInt("page", 0).coerceIn(0, engine.pageCount - 1)
        pageView.zoom = finiteValue(state, "zoom", 1f, 1f, 4f)
        pageView.rotation = ((state.optInt("rotation", 0) / 90) * 90).mod(360)
        pageView.panX = finiteValue(state, "x", 0f, -2f, 2f)
        pageView.panY = finiteValue(state, "y", 0f, -2f, 2f)
        selectedFit = if (pageView.zoom == 1f && pageView.panX == 0f && pageView.panY == 0f) "page" else null
        pageView.contrast = finiteValue(state, "contrast", repository.settings.value.contrast, 0.5f, 2.5f)
        autoCrop = state.optBoolean("autoCrop", false)
        state.optJSONArray("crop")?.let { values -> if (values.length() == 4) {
            val rect = RectF(values.optDouble(0, 0.0).toFloat(), values.optDouble(1, 0.0).toFloat(),
                values.optDouble(2, 1.0).toFloat(), values.optDouble(3, 1.0).toFloat())
            if (rect.left >= 0 && rect.top >= 0 && rect.right <= 1 && rect.bottom <= 1 && rect.width() > 0.1f && rect.height() > 0.1f) pageView.crop = rect
        } }
    }

    private fun finiteValue(state: JSONObject, name: String, fallback: Float, minimum: Float, maximum: Float): Float =
        state.optDouble(name, fallback.toDouble()).toFloat().takeIf { it.isFinite() }?.coerceIn(minimum, maximum) ?: fallback

    private fun viewPosition(rectangles: List<RectF> = emptyList()): String = JSONObject().apply {
        put("format", "PDF"); put("page", page); put("zoom", pageView.zoom.toDouble()); put("rotation", pageView.rotation)
        put("x", pageView.panX.toDouble()); put("y", pageView.panY.toDouble()); put("autoCrop", autoCrop)
        put("contrast", pageView.contrast.toDouble()); put("crop", rectJson(pageView.crop))
        if (rectangles.isNotEmpty()) put("rectangles", JSONArray().apply { rectangles.forEach { put(rectJson(it)) } })
    }.toString()

    private fun saveViewPosition() {
        locationChanged(viewPosition(), (page + 1.0) / engine.pageCount.coerceAtLeast(1))
        updateReadingStatus("${page + 1} / ${engine.pageCount}")
    }

    private fun renderCurrentPage(recalculateAutoCrop: Boolean = true) {
        if (!::engine.isInitialized || engine.pageCount == 0 || isDestroyed || pageView.isCropEditing) return
        refreshAppearance()
        val generation = ++renderGeneration
        val requestedPage = page
        val requestedWidth = pageView.width
        val requestedZoom = pageView.zoom
        val detectMargins = autoCrop && recalculateAutoCrop && restoredCropEditor == null
        renderJob?.cancel()
        pageView.clearSelection()
        renderJob = lifecycleScope.launch {
            var unownedImage: PdfPageImage? = null
            try {
                // Record ownership before dispatching back to Main, including canceled renders.
                val image = withContext(Dispatchers.IO) {
                    engine.render(requestedPage, requestedWidth, requestedZoom).also { unownedImage = it }
                }
                if (generation != renderGeneration || requestedPage != page || isDestroyed) return@launch
                val detected = if (detectMargins) withContext(Dispatchers.Default) { whiteMargins(image.bitmap) } else null
                if (generation != renderGeneration || requestedPage != page || isDestroyed) return@launch
                if (detected != null) pageView.crop = detected
                refreshAppearance()
                pageView.image = image
                unownedImage = null
                pageView.highlights = annotations.filter { it.type != AnnotationType.BOOKMARK }.flatMap { annotation ->
                    runCatching { JSONObject(annotation.locator) }.getOrNull()?.takeIf { it.optInt("page", -1) == page }
                        ?.optJSONArray("rectangles")?.let(::readRects).orEmpty()
                }
                pageView.searchHighlights = pendingHit?.takeIf { it.page == page }?.rectangles.orEmpty()
                pendingHit = null
                pageView.invalidate()
                saveViewPosition()
                if (image.truncated) toast("עמוד גדול במיוחד: בחירת טקסט מוגבלת ל-100,000 תווים הראשונים")
                restoredCropEditor?.let { restored ->
                    restoredCropEditor = null
                    beginCropEditor(restored.draft, restored.automatic)
                }
            } catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (error: Throwable) { showError(error) }
            finally { unownedImage?.bitmap?.recycle() }
        }
    }

    override fun turnPage(forward: Boolean) {
        if (!::engine.isInitialized || engine.pageCount == 0 || pageView.isCropEditing) return
        val next = (page + if (forward) 1 else -1).coerceIn(0, engine.pageCount - 1)
        if (next == page) return
        page = next; pageView.panX = 0f; pageView.panY = 0f
        eink.pageTurn(repository.settings.value.refreshEveryPages)
        renderCurrentPage()
    }

    override fun returnFromNavigation(): Boolean {
        if (::pageView.isInitialized && pageView.isCropEditing) { cancelCropEditor(); return true }
        val previous = history.removeLastOrNull() ?: return false
        returnLocator = history.lastOrNull()
        restoreView(previous); renderCurrentPage(); return true
    }

    private fun rememberPosition() {
        history.addLast(viewPosition())
        returnLocator = history.last()
    }

    override fun openSavedLocator(locator: String) {
        if (locator.isBlank() || pageView.isCropEditing) return
        activity()
        rememberPosition()
        restoreView(locator)
        renderCurrentPage()
    }

    private fun savedPage(locator: String) = runCatching { JSONObject(locator).optInt("page", -1) }.getOrDefault(-1)

    override fun sameLocation(saved: String, current: String) = savedPage(saved).let { it >= 0 && it == savedPage(current) }

    override fun locationLabel(locator: String) = savedPage(locator).takeIf { it >= 0 }?.let { "עמוד ${it + 1}" }

    override fun annotationsChanged() = reloadAnnotations()

    override fun railPosition(locator: String) = savedPage(locator).takeIf { it >= 0 }?.plus(1)

    override fun showReaderMenu() {
        if (!::pageView.isInitialized || pageView.isCropEditing) return
        var menuPage by mutableIntStateOf(page + 1)
        var menuOrigin: String? = viewPosition()
        showReaderMenuSheet(::searchDialog, location = { dismiss, returnTo, onReturn ->
            // Every jump from one menu opening returns to where the reader opened it.
            val jump = { target: Int ->
                menuOrigin?.let { origin -> history.addLast(origin); returnLocator = origin; menuOrigin = null }
                goToPage(target - 1, remember = false)
            }
            ReaderJumpControl(menuPage, engine.pageCount, "עמוד",
                onPreviewJump = { menuPage = it; jump(it) },
                onConfirmedJump = { dismiss(); jump(it) }, returnTo = returnTo, onReturn = onReturn)
        }, quick = {
            ReaderToolRows(listOf(
                ReaderTool("התאמה לעמוד", Icons.Outlined.FitScreen, {
                    selectedFit = "page"
                    pageView.zoom = 1f; pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage()
                }, active = selectedFit == "page"),
                ReaderTool("התאמה לרוחב", Icons.Outlined.WidthFull, ::fitWidth, active = selectedFit == "width")
            ))
        }, tools = { dismiss ->
            readerTools(null, "תצוגת PDF", ::displaySettings, displayIcon = Icons.Outlined.Tune,
                extra = ReaderTool("חיתוך שוליים", Icons.Outlined.Crop, { dismiss(); cropDialog() },
                    active = appearance.croppedPercent > 0))
        })
    }

    private fun displaySettings() {
        showReaderSheet("תצוגת PDF", "הגדרות תצוגה לספר הנוכחי") { dismiss ->
            val current = appearance
            ReaderAction("חיתוך שוליים", Icons.Outlined.Crop, { dismiss(); cropDialog() }, subtitle = when {
                current.automaticCrop -> "חיתוך אוטומטי · הוסרו ${current.croppedPercent}% משטח העמוד"
                current.croppedPercent > 0 -> "הוסרו ${current.croppedPercent}% משטח העמוד"
                else -> "ללא חיתוך · הקטנת השוליים הלבנים"
            })
            ReaderAction("סיבוב 90 מעלות", Icons.Outlined.Rotate90DegreesCcw, {
                selectedFit = if (pageView.zoom == 1f) "page" else null
                pageView.rotation = (pageView.rotation + 90) % 360
                renderCurrentPage()
            }, subtitle = "סיבוב נוכחי: ${current.rotation}°")
            ReaderAction("ניגודיות", Icons.Outlined.Contrast, ::contrastDialog,
                subtitle = "${(current.contrast * 100).roundToInt()}% · תצוגה מקדימה לפני החלה")
        }
    }

    private fun goToPage(target: Int, remember: Boolean = true) {
        if (target !in 0 until engine.pageCount || target == page) return
        activity(); if (remember) rememberPosition(); page = target
        pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage()
    }

    private fun fitWidth() {
        val image = pageView.image ?: return
        val crop = pageView.crop
        val aspect = if (pageView.rotation % 180 == 0) image.bitmap.height * crop.height() / (image.bitmap.width * crop.width())
            else image.bitmap.width * crop.width() / (image.bitmap.height * crop.height())
        pageView.zoom = maxOf(1f, pageView.width * aspect / pageView.height.coerceAtLeast(1)).coerceAtMost(4f)
        selectedFit = "width"
        pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage()
    }

    private fun contrastDialog() {
        val preview = previewBitmap()
        var value by mutableFloatStateOf(pageView.contrast)
        showReaderSheet("ניגודיות", "100% היא ניגודיות המקור", footer = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = ::backReaderSheet, modifier = Modifier.heightIn(min = 48.dp)) { Text("ביטול") }
                TextButton(onClick = {
                    pageView.contrast = value
                    pageView.invalidate()
                    refreshAppearance()
                    saveViewPosition()
                    backReaderSheet()
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("החלה", fontWeight = FontWeight.SemiBold) }
            }
        }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                pdfPreview(preview, contrast = value, description = "תצוגה מקדימה של ניגודיות העמוד")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${(value * 100).roundToInt()}%", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { value = 1f }, modifier = Modifier.heightIn(min = 48.dp)) { Text("איפוס") }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = { value = ((value * 10).roundToInt() - 1).coerceAtLeast(5) / 10f },
                        enabled = value > 0.5f, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.Remove, "הפחתת ניגודיות", Modifier.size(18.dp))
                    }
                    NinaSlider(value, { value = it }, valueRange = 0.5f..2.5f, steps = 19,
                        modifier = Modifier.weight(1f).semantics {
                            contentDescription = "ניגודיות"
                            stateDescription = "${(value * 100).roundToInt()}%"
                        })
                    IconButton(onClick = { value = ((value * 10).roundToInt() + 1).coerceAtMost(25) / 10f },
                        enabled = value < 2.5f, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.Add, "הגברת ניגודיות", Modifier.size(18.dp))
                    }
                }
            }
        }
    }

    private fun cropDialog() {
        beginCropEditor(RectF(pageView.crop), autoCrop)
    }

    private fun beginCropEditor(draft: RectF, automatic: Boolean) {
        if (pageView.image?.bitmap?.isRecycled != false || pageView.isCropEditing) return
        ++cropSession
        ++renderGeneration
        draftAutoCrop = automatic
        pageView.beginCropEditing(draft)
        cropDraftState = pageView.cropDraft
        cropToolbar.visibility = View.VISIBLE
        activity()
    }

    private fun invalidateAutoCropDraft() {
        ++cropRevision
        ++autoRequest
        autoCropJob?.cancel()
        autoCropJob = null
        detectingCrop = false
    }

    private fun resetCropDraft() {
        invalidateAutoCropDraft()
        draftAutoCrop = false
        pageView.updateCropDraft(RectF(0f, 0f, 1f, 1f), notify = false)
        cropDraftState = pageView.cropDraft
    }

    private fun detectCropDraft() {
        if (!pageView.isCropEditing) return
        val source = pageView.image?.bitmap?.takeUnless { it.isRecycled } ?: return
        // Detection owns a copy; neither cancellation nor a later render can recycle its input.
        val snapshot = try { source.copy(Bitmap.Config.ARGB_8888, false) ?: return }
            catch (error: Throwable) { showError(error); return }
        autoCropJob?.cancel()
        val session = cropSession
        val revision = cropRevision
        val request = ++autoRequest
        detectingCrop = true
        autoCropJob = lifecycleScope.launch {
            try {
                val detected = withContext(Dispatchers.Default) { whiteMargins(snapshot) }
                if (session == cropSession && revision == cropRevision && request == autoRequest && pageView.isCropEditing) {
                    pageView.updateCropDraft(detected, notify = false)
                    cropDraftState = pageView.cropDraft
                    draftAutoCrop = true
                    ++cropRevision
                }
            } catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (error: Throwable) { if (session == cropSession) showError(error) }
            finally {
                snapshot.recycle()
                if (request == autoRequest) detectingCrop = false
            }
        }
    }

    private fun endCropEditor() {
        ++cropSession
        ++renderGeneration
        invalidateAutoCropDraft()
        pageView.endCropEditing()
        cropDraftState = null
        cropToolbar.visibility = View.GONE
    }

    private fun applyCropEditor() {
        if (detectingCrop) return
        val draft = pageView.cropDraft ?: return
        val automatic = draftAutoCrop
        endCropEditor()
        pageView.crop = draft
        autoCrop = automatic
        pageView.zoom = 1f
        pageView.panX = 0f
        pageView.panY = 0f
        selectedFit = "page"
        activity()
        saveViewPosition()
        renderCurrentPage(recalculateAutoCrop = false)
    }

    private fun cancelCropEditor() {
        if (!pageView.isCropEditing) return
        endCropEditor()
        // Committed crop, zoom, pan and automatic mode were never changed by editing.
        pageView.invalidate()
    }

    override fun interceptReaderKeyEvent(event: KeyEvent): Boolean? {
        if (!::pageView.isInitialized || !pageView.isCropEditing) return null
        return event.keyCode in setOf(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_UP)
    }

    /** A small owned bitmap keeps a sheet preview independent of page rendering and recycling. */
    private fun previewBitmap(): Bitmap? {
        val source = pageView.image?.bitmap?.takeUnless { it.isRecycled } ?: return null
        val scale = minOf(1f, 480f / source.width, 480f / source.height)
        val resized = Bitmap.createScaledBitmap(source, (source.width * scale).roundToInt().coerceAtLeast(1),
            (source.height * scale).roundToInt().coerceAtLeast(1), true)
        return if (resized === source) source.copy(Bitmap.Config.ARGB_8888, false) else resized
    }

    @Composable
    private fun pdfPreview(bitmap: Bitmap?, description: String, contrast: Float = pageView.contrast) {
        DisposableEffect(bitmap) { onDispose { bitmap?.recycle() } }
        val image = remember(bitmap) { bitmap?.asImageBitmap() }
        val filter = remember(contrast) {
            val offset = 128f * (1f - contrast)
            ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
                contrast, 0f, 0f, 0f, offset, 0f, contrast, 0f, 0f, offset,
                0f, 0f, contrast, 0f, offset, 0f, 0f, 0f, 1f, 0f)))
        }
        val height = if (LocalConfiguration.current.screenHeightDp < 500) 96.dp else 120.dp
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.small) {
            if (image == null) Text("תצוגה מקדימה תהיה זמינה לאחר טעינת העמוד", Modifier.fillMaxWidth().padding(8.dp),
                style = MaterialTheme.typography.bodySmall)
            else Canvas(Modifier.fillMaxWidth().height(height).padding(4.dp).semantics { contentDescription = description }) {
                val scale = minOf(size.width / image.width, size.height / image.height)
                val width = image.width * scale; val imageHeight = image.height * scale
                val x = (size.width - width) / 2; val y = (size.height - imageHeight) / 2
                drawImage(image, dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
                    dstSize = IntSize(width.roundToInt(), imageHeight.roundToInt()), colorFilter = filter)
            }
        }
    }

    /** One sheet shows the chosen passage with every action on the same level. */
    private fun selectText(start: Int, end: Int) {
        activity()
        lifecycleScope.launch { runCatching {
            val selection = engine.selection(page, start, end)
            if (selection.quote.isBlank()) { toast("אין טקסט בנקודת הבחירה"); pageView.clearSelection(); return@runCatching }
            val locator = viewPosition(selection.rectangles)
            showReaderSheet("טקסט שנבחר", onClosed = { pageView.clearSelection() }) { dismiss ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(selection.quote.take(2000), Modifier.padding(12.dp), style = MaterialTheme.typography.bodyLarge,
                        maxLines = 6, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                ReaderActionBar(listOf(
                    ReaderTool("הדגשה", Icons.Outlined.BorderColor, {
                        dismiss(); saveAnnotation(AnnotationType.HIGHLIGHT, selection.quote, locator = locator, message = "ההדגשה נשמרה")
                    }),
                    ReaderTool("הערה", Icons.Outlined.EditNote, {
                        dismiss(); askText("הערה") { note -> saveAnnotation(AnnotationType.NOTE, selection.quote, note, locator) }
                    }),
                    ReaderTool("העתקה", Icons.Outlined.ContentCopy, { dismiss(); copyText(selection.quote) }),
                    ReaderTool("שיתוף", Icons.Outlined.Share, { dismiss(); shareText(selection.quote) }),
                    ReaderTool("פתיחה באפליקציה", Icons.Outlined.OpenInNew, { dismiss(); externalTextAction(selection.quote) }),
                ))
            }
        }.onFailure { showError(it) } }
    }

    private fun reloadAnnotations() { lifecycleScope.launch {
        annotations = repository.snapshot().annotations.filter { it.bookId == bookId && !it.deleted && it.contentVersion == book?.contentVersion }
        renderCurrentPage()
    } }

    private fun searchDialog() {
        askSearch("חיפוש במסמך", offerMarks = true) { query, ignoreMarks ->
            searchJob?.cancel()
            val busy = AlertDialog.Builder(this).setTitle("מחפש במסמך").setMessage("החיפוש עובר על כל העמודים. אפשר לבטל ולהמשיך לקרוא")
                .setNegativeButton("ביטול") { _, _ -> searchJob?.cancel() }.create()
            busy.setOnCancelListener { searchJob?.cancel() }; busy.show(); styleReaderDialog(busy)
            searchJob = lifecycleScope.launch {
                try {
                    val results = engine.search(query, ignoreMarks)
                    busy.dismiss()
                    if (results.isEmpty()) toast("לא נמצאו תוצאות בשכבת הטקסט עבור “$query”") else showRtlListDialog(
                        if (results.size >= 500) "500 תוצאות ראשונות" else "${results.size} תוצאות",
                        results.map { "עמוד ${it.page + 1}: ${it.quote}" }) { index ->
                            activity(); rememberPosition(); pendingHit = results[index]; page = results[index].page
                            selectedFit = "page"
                            pageView.zoom = 1f; pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage()
                        }
                } catch (error: kotlinx.coroutines.CancellationException) { throw error }
                catch (error: Throwable) { showError(error) }
                finally { busy.dismiss() }
            }
        }
    }

    override fun onDestroy() {
        ++cropSession
        ++renderGeneration
        autoCropJob?.cancel()
        super.onDestroy()
        if (::pageView.isInitialized) pageView.recycle()
        if (::engine.isInitialized) CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { engine.close() }
    }

    private fun rectJson(rect: RectF) = JSONArray(listOf(rect.left.toDouble(), rect.top.toDouble(), rect.right.toDouble(), rect.bottom.toDouble()))
    private fun readRects(array: JSONArray): List<RectF> = (0 until array.length()).mapNotNull { index ->
        array.optJSONArray(index)?.takeIf { it.length() == 4 }?.let { RectF(it.optDouble(0).toFloat(), it.optDouble(1).toFloat(), it.optDouble(2).toFloat(), it.optDouble(3).toFloat()) }
            ?.takeIf { rect -> listOf(rect.left, rect.top, rect.right, rect.bottom).all { it.isFinite() && it in 0f..1f } && rect.width() > 0 && rect.height() > 0 }
    }

    private fun whiteMargins(bitmap: Bitmap): RectF {
        var left = bitmap.width; var top = bitmap.height; var right = 0; var bottom = 0
        val stride = 6
        for (y in 0 until bitmap.height step stride) for (x in 0 until bitmap.width step stride) {
            val pixel = bitmap.getPixel(x, y)
            if (Color.red(pixel) < 240 || Color.green(pixel) < 240 || Color.blue(pixel) < 240) {
                left = minOf(left, x); top = minOf(top, y); right = maxOf(right, x); bottom = maxOf(bottom, y)
            }
        }
        if (right <= left || bottom <= top) return RectF(0f, 0f, 1f, 1f)
        val padding = 0.015f
        return RectF((left.toFloat() / bitmap.width - padding).coerceAtLeast(0f), (top.toFloat() / bitmap.height - padding).coerceAtLeast(0f),
            (right.toFloat() / bitmap.width + padding).coerceAtMost(1f), (bottom.toFloat() / bitmap.height + padding).coerceAtMost(1f))
    }
}
