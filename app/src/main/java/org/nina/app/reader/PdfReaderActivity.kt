package org.nina.app.reader

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.widget.CheckBox
import android.widget.EditText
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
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
            contrast = repository.settings.value.contrast.coerceIn(0.5f, 2.5f)
        }
        setContentView(pageView)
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

    private fun saveViewPosition() = locationChanged(viewPosition(), (page + 1.0) / engine.pageCount.coerceAtLeast(1))

    private fun renderCurrentPage() {
        if (!::engine.isInitialized || engine.pageCount == 0 || isDestroyed) return
        refreshAppearance()
        renderJob?.cancel()
        pageView.clearSelection()
        renderJob = lifecycleScope.launch {
            try {
                val image = engine.render(page, pageView.width, pageView.zoom)
                if (autoCrop) pageView.crop = withContext(Dispatchers.Default) { whiteMargins(image.bitmap) }
                refreshAppearance()
                pageView.image = image
                pageView.highlights = annotations.filter { it.type != AnnotationType.BOOKMARK }.flatMap { annotation ->
                    runCatching { JSONObject(annotation.locator) }.getOrNull()?.takeIf { it.optInt("page", -1) == page }
                        ?.optJSONArray("rectangles")?.let(::readRects).orEmpty()
                }
                pageView.searchHighlights = pendingHit?.takeIf { it.page == page }?.rectangles.orEmpty()
                pendingHit = null
                pageView.invalidate()
                saveViewPosition()
                if (image.truncated) toast("עמוד גדול במיוחד: בחירת טקסט מוגבלת ל-100,000 תווים הראשונים")
            } catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (error: Throwable) { showError(error) }
        }
    }

    override fun turnPage(forward: Boolean) {
        if (!::engine.isInitialized || engine.pageCount == 0) return
        val next = (page + if (forward) 1 else -1).coerceIn(0, engine.pageCount - 1)
        if (next == page) return
        page = next; pageView.panX = 0f; pageView.panY = 0f
        eink.pageTurn(repository.settings.value.refreshEveryPages)
        renderCurrentPage()
    }

    override fun returnFromNavigation(): Boolean {
        val previous = history.removeLastOrNull() ?: return false
        restoreView(previous); renderCurrentPage(); return true
    }

    override fun openSavedLocator(locator: String) {
        if (locator.isBlank()) return
        activity()
        history.addLast(viewPosition())
        restoreView(locator)
        renderCurrentPage()
    }

    override fun showReaderMenu() {
        if (!::pageView.isInitialized) return
        var menuPage by mutableIntStateOf(page + 1)
        showReaderSheet(book?.title ?: "PDF", navigation = { dismiss ->
            ReaderJumpControl(menuPage, engine.pageCount, "עמוד",
                onPreviewJump = { menuPage = it; goToPage(it - 1) },
                onConfirmedJump = { dismiss(); goToPage(it - 1) })
            ReaderPrimaryTools(dismiss, ::searchDialog)
        }) { dismiss ->
            ReaderToolRows(listOf(
                ReaderTool("התאמה לעמוד", Icons.Outlined.FitScreen, {
                    selectedFit = "page"
                    pageView.zoom = 1f; pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage()
                }, active = selectedFit == "page"),
                ReaderTool("התאמה לרוחב", Icons.Outlined.WidthFull, ::fitWidth, active = selectedFit == "width")
            ))
            ReaderSecondaryTools(::displaySettings, "תצוגת PDF")
        }
    }

    private fun displaySettings() {
        showReaderSheet("תצוגת PDF", "הגדרות תצוגה לספר הנוכחי") {
            val current = appearance
            ReaderAction("חיתוך שוליים", Icons.Outlined.Crop, ::cropDialog, subtitle = when {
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

    private fun goToPage(target: Int) {
        if (target !in 0 until engine.pageCount || target == page) return
        activity(); history.addLast(viewPosition()); page = target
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

    @OptIn(ExperimentalLayoutApi::class)
    private fun cropDialog() {
        val preview = previewBitmap()
        var crop by mutableStateOf(RectF(pageView.crop))
        var manual by mutableStateOf(false)
        showReaderSheet("חיתוך שוליים", "האזור במסגרת יישאר בתצוגה", footer = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = {
                    autoCrop = false
                    selectedFit = if (pageView.zoom == 1f) "page" else null
                    pageView.crop = crop
                    renderCurrentPage()
                    backReaderSheet()
                }, Modifier.heightIn(min = 48.dp)) { Text("החלת החיתוך", fontWeight = FontWeight.SemiBold) }
            }
        }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                pdfPreview(preview, crop = crop, description = "תצוגה מקדימה של חיתוך השוליים")
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { crop = RectF(0f, 0f, 1f, 1f) }, Modifier.heightIn(min = 48.dp)) { Text("איפוס") }
                    TextButton(onClick = { crop = RectF(0.05f, 0.05f, 0.95f, 0.95f) }, Modifier.heightIn(min = 48.dp)) {
                        Text("5%", modifier = Modifier.semantics { contentDescription = "חיתוך 5% מכל צד" })
                    }
                    TextButton(onClick = {
                        autoCrop = true
                        selectedFit = if (pageView.zoom == 1f) "page" else null
                        renderCurrentPage()
                        backReaderSheet()
                    }, modifier = Modifier.heightIn(min = 48.dp)) { Text("חיתוך אוטומטי") }
                }
                TextButton(onClick = { manual = !manual }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .semantics { stateDescription = if (manual) "פתוח" else "סגור" }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("כוונון כל צד", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Icon(if (manual) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
                }
                if (manual) listOf("שמאל", "למעלה", "ימין", "למטה").forEachIndexed { index, label ->
                    val amount = when (index) { 0 -> crop.left; 1 -> crop.top; 2 -> 1 - crop.right; else -> 1 - crop.bottom }
                    fun change(value: Float) {
                        crop = RectF(crop).apply { when (index) { 0 -> left = value; 1 -> top = value; 2 -> right = 1 - value; else -> bottom = 1 - value } }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Column(Modifier.widthIn(min = 48.dp, max = 80.dp)) {
                            Text(label, style = MaterialTheme.typography.bodySmall)
                            Text("${(amount * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
                        }
                        IconButton(onClick = { change((amount - 0.01f).coerceAtLeast(0f)) }, enabled = amount > 0f,
                            modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Remove, "הפחתת חיתוך $label", Modifier.size(18.dp)) }
                        NinaSlider(amount, ::change, valueRange = 0f..0.4f, steps = 39, modifier = Modifier.weight(1f).semantics {
                            contentDescription = "חיתוך $label"
                            stateDescription = "${(amount * 100).roundToInt()}%"
                        })
                        IconButton(onClick = { change((amount + 0.01f).coerceAtMost(0.4f)) }, enabled = amount < 0.4f,
                            modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Add, "הגדלת חיתוך $label", Modifier.size(18.dp)) }
                    }
                }
            }
        }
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
    private fun pdfPreview(bitmap: Bitmap?, description: String, crop: RectF? = null, contrast: Float = pageView.contrast) {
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
                if (crop != null) {
                    val shade = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f)
                    drawRect(shade, Offset(x, y), Size(width, imageHeight * crop.top))
                    drawRect(shade, Offset(x, y + imageHeight * crop.bottom), Size(width, imageHeight * (1 - crop.bottom)))
                    drawRect(shade, Offset(x, y + imageHeight * crop.top), Size(width * crop.left, imageHeight * crop.height()))
                    drawRect(shade, Offset(x + width * crop.right, y + imageHeight * crop.top), Size(width * (1 - crop.right), imageHeight * crop.height()))
                    drawRect(androidx.compose.ui.graphics.Color.Black, Offset(x + width * crop.left, y + imageHeight * crop.top),
                        Size(width * crop.width(), imageHeight * crop.height()), style = Stroke(2.dp.toPx()))
                }
            }
        }
    }

    private fun selectText(start: Int, end: Int) {
        activity()
        lifecycleScope.launch { runCatching {
            val selection = engine.selection(page, start, end)
            if (selection.quote.isBlank()) { toast("אין טקסט בנקודת הבחירה"); return@runCatching }
            val locator = viewPosition(selection.rectangles)
            AlertDialog.Builder(this@PdfReaderActivity).setTitle("טקסט שנבחר")
                .setMessage(selection.quote.take(2000))
                .setPositiveButton("העתקה") { _, _ -> copyText(selection.quote); pageView.clearSelection() }
                .setNeutralButton("הדגשה / הערה") { _, _ -> AlertDialog.Builder(this@PdfReaderActivity)
                    .setItems(arrayOf("הדגשה", "הערה", "שיתוף הטקסט", "פתיחה באפליקציה")) { _, option -> when (option) {
                        0 -> saveAnnotation(AnnotationType.HIGHLIGHT, selection.quote, locator = locator) { reloadAnnotations() }
                        1 -> askText("הערה") { note -> saveAnnotation(AnnotationType.NOTE, selection.quote, note, locator) { reloadAnnotations() } }
                        2 -> shareText(selection.quote)
                        3 -> externalTextAction(selection.quote)
                    }; pageView.clearSelection() }.show() }
                .setNegativeButton("ביטול") { _, _ -> pageView.clearSelection() }.show()
        }.onFailure { showError(it) } }
    }

    private fun reloadAnnotations() { lifecycleScope.launch {
        annotations = repository.snapshot().annotations.filter { it.bookId == bookId && !it.deleted && it.contentVersion == book?.contentVersion }
        renderCurrentPage()
    } }

    private fun searchDialog() {
        val field = EditText(this)
        val ignore = CheckBox(this).apply { text = "התעלמות מניקוד וטעמים"; isChecked = true }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(field); addView(ignore) }
        AlertDialog.Builder(this).setTitle("חיפוש PDF").setView(layout).setPositiveButton("חיפוש") { _, _ ->
            val query = field.text.toString().trim(); if (query.isBlank()) return@setPositiveButton
            searchJob?.cancel()
            val busy = AlertDialog.Builder(this).setTitle("חיפוש במסמך").setMessage("מחפש בכל עמודי המסמך. אפשר לבטל ולהמשיך לקרוא")
                .setNegativeButton("ביטול") { _, _ -> searchJob?.cancel() }.create()
            busy.setOnCancelListener { searchJob?.cancel() }; busy.show()
            searchJob = lifecycleScope.launch {
                try {
                    val results = engine.search(query, ignore.isChecked)
                    busy.dismiss()
                    if (results.isEmpty()) toast("לא נמצאו תוצאות בשכבת הטקסט") else showRtlListDialog("תוצאות (עד 500)",
                        results.map { "עמוד ${it.page + 1}: ${it.quote}" }) { index ->
                            activity(); history.addLast(viewPosition()); pendingHit = results[index]; page = results[index].page
                            selectedFit = "page"
                            pageView.zoom = 1f; pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage()
                        }
                } catch (error: kotlinx.coroutines.CancellationException) { throw error }
                catch (error: Throwable) { showError(error) }
                finally { busy.dismiss() }
            }
        }.setNegativeButton("ביטול", null).show()
    }

    override fun onDestroy() {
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
