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
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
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

    override suspend fun openReader(uri: String) {
        engine = PdfiumEngine(this)
        pageView = PdfPageView(this).apply {
            onTap = { tapAt(it, width) }
            onSelection = { start, end -> selectText(start, end) }
            onViewChanged = { activity(); saveViewPosition(); renderCurrentPage() }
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
        renderJob?.cancel()
        pageView.clearSelection()
        renderJob = lifecycleScope.launch {
            try {
                val image = engine.render(page, pageView.width, pageView.zoom)
                if (autoCrop) pageView.crop = withContext(Dispatchers.Default) { whiteMargins(image.bitmap) }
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

    override fun showReaderMenu() {
        if (!::pageView.isInitialized) return
        showReaderSheet(book?.title ?: "PDF", footer = { dismiss -> ReaderLibraryFooter(dismiss) }) { dismiss ->
            var tab by remember { mutableIntStateOf(0) }
            TabRow(selectedTabIndex = tab) {
                listOf("ניווט", "תצוגה", "עוד").forEachIndexed { index, label -> Tab(selected = tab == index, onClick = { tab = index }, text = { Text(label) }) }
            }
            when (tab) {
                0 -> {
                    var target by remember { mutableStateOf((page + 1).toString()) }
                    val number = target.toIntOrNull()
                    val valid = number != null && number in 1..engine.pageCount
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(target, { target = it }, Modifier.weight(1f).semantics { contentDescription = "מעבר לעמוד" },
                            prefix = { Text("עמוד", style = MaterialTheme.typography.labelLarge) },
                            singleLine = true, isError = !valid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { if (valid) { dismiss(); goToPage(number!! - 1) } }),
                            suffix = { Text("/ ${engine.pageCount}", style = MaterialTheme.typography.labelSmall) })
                        Button(enabled = valid, onClick = { dismiss(); goToPage(number!! - 1) }) { Text("מעבר") }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ReaderQuickAction("חיפוש", Icons.Outlined.Search, { dismiss(); searchDialog() }, Modifier.weight(1f))
                        ReaderQuickAction("סימנייה", Icons.Outlined.BookmarkAdd, { dismiss(); saveAnnotation(AnnotationType.BOOKMARK) }, Modifier.weight(1f))
                    }
                }
                1 -> {
                    ReaderAction("חיתוך שוליים", Icons.Outlined.Crop, { dismiss(); cropDialog() }, if (autoCrop) "חיתוך אוטומטי פעיל" else "תצוגה מקדימה והתאמה לכל צד")
                    ReaderAction("התאמה לעמוד", Icons.Outlined.FitScreen, { dismiss(); pageView.zoom = 1f; pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage() })
                    ReaderAction("התאמה לרוחב", Icons.Outlined.WidthFull, { dismiss(); fitWidth() })
                    ReaderAction("סיבוב 90 מעלות", Icons.Outlined.Rotate90DegreesCcw, { dismiss(); pageView.rotation = (pageView.rotation + 90) % 360; renderCurrentPage() })
                    ReaderAction("ניגודיות", Icons.Outlined.Contrast, { dismiss(); showReaderSlider("ניגודיות", pageView.contrast, 0.5f..2.5f,
                        format = { "${(it * 100).roundToInt()}%" }) { pageView.contrast = it; pageView.invalidate(); saveViewPosition() } })
                }
                else -> {
                    ReaderAction("כפתורים ואזורי הקשה", Icons.Outlined.TouchApp, { dismiss(); inputSettings() })
                    ReaderAction("רענון מלא", Icons.Outlined.Refresh, { dismiss(); if (!eink.fullRefresh()) toast("בוצע רענון Android; רענון חומרת BOOX אינו זמין") })
                }
            }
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
        pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage()
    }

    private fun cropDialog() {
        val image = pageView.image?.bitmap?.asImageBitmap()
        var crop by mutableStateOf(RectF(pageView.crop))
        showReaderSheet("חיתוך שוליים", "התאימו את המסגרת, ואז החילו על הספר", footer = { dismiss ->
            Button(onClick = { dismiss(); autoCrop = false; pageView.crop = crop; renderCurrentPage() },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { Text("החלת החיתוך") }
        }) { dismiss ->
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (image != null) Canvas(Modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = "תצוגה מקדימה של חיתוך השוליים" }) {
                    val scale = minOf(size.width / image.width, size.height / image.height)
                    val width = image.width * scale; val height = image.height * scale
                    val x = (size.width - width) / 2; val y = (size.height - height) / 2
                    drawImage(image, dstOffset = androidx.compose.ui.unit.IntOffset(x.roundToInt(), y.roundToInt()),
                        dstSize = androidx.compose.ui.unit.IntSize(width.roundToInt(), height.roundToInt()))
                    val shade = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.3f)
                    drawRect(shade, Offset(x, y), Size(width, height * crop.top))
                    drawRect(shade, Offset(x, y + height * crop.bottom), Size(width, height * (1 - crop.bottom)))
                    drawRect(shade, Offset(x, y + height * crop.top), Size(width * crop.left, height * crop.height()))
                    drawRect(shade, Offset(x + width * crop.right, y + height * crop.top), Size(width * (1 - crop.right), height * crop.height()))
                    drawRect(androidx.compose.ui.graphics.Color.Black, Offset(x + width * crop.left, y + height * crop.top),
                        Size(width * crop.width(), height * crop.height()), style = Stroke(2.dp.toPx()))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { crop = RectF(0f, 0f, 1f, 1f) }, Modifier.weight(1f)) { Text("איפוס") }
                    OutlinedButton(onClick = { crop = RectF(0.05f, 0.05f, 0.95f, 0.95f) }, Modifier.weight(1f)) { Text("5%") }
                    OutlinedButton(onClick = { dismiss(); autoCrop = true; renderCurrentPage() }, Modifier.weight(1f)) { Text("אוטומטי") }
                }
                listOf("שמאל", "למעלה", "ימין", "למטה").forEachIndexed { index, label ->
                    val amount = when (index) { 0 -> crop.left; 1 -> crop.top; 2 -> 1 - crop.right; else -> 1 - crop.bottom }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("$label\n${(amount * 100).roundToInt()}%", Modifier.widthIn(min = 56.dp), style = MaterialTheme.typography.labelLarge)
                        Slider(amount, { value -> crop = RectF(crop).apply { when (index) { 0 -> left = value; 1 -> top = value; 2 -> right = 1 - value; else -> bottom = 1 - value } } },
                            valueRange = 0f..0.4f, modifier = Modifier.weight(1f).semantics {
                                contentDescription = "חיתוך $label"
                                stateDescription = "${(amount * 100).roundToInt()}%"
                            })
                    }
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
                    if (results.isEmpty()) toast("לא נמצאו תוצאות בשכבת הטקסט") else AlertDialog.Builder(this@PdfReaderActivity)
                        .setTitle("תוצאות (עד 500)").setItems(results.map { "עמוד ${it.page + 1}: ${it.quote}" }.toTypedArray()) { _, index ->
                            activity(); history.addLast(viewPosition()); pendingHit = results[index]; page = results[index].page
                            pageView.zoom = 1f; pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage()
                        }.show()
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
