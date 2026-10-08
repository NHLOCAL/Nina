package org.nina.app.reader

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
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
                if (image.text.isBlank()) toast("בעמוד זה אין שכבת טקסט; חיפוש ובחירת טקסט אינם זמינים כאן")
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
        val options = arrayOf("המשך קריאה", "חיפוש במסמך", "מעבר לעמוד", "סימנייה", "התאמה לעמוד", "התאמה לרוחב", "סיבוב 90 מעלות", "חיתוך שוליים", "חיתוך שוליים אוטומטי: ${if (autoCrop) "פעיל" else "כבוי"}", "ניגודיות", "רענון מלא", "יציאה לספרייה", "כפתורים ואזורי הקשה")
        AlertDialog.Builder(this).setTitle("${book?.title ?: "PDF"} | ${page + 1}/${engine.pageCount}").setItems(options) { _, index -> when (index) {
            1 -> searchDialog()
            2 -> askText("מספר עמוד (1 עד ${engine.pageCount})") { value -> value.toIntOrNull()?.takeIf { it in 1..engine.pageCount }?.let {
                history.addLast(viewPosition()); page = it - 1; pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage()
            } }
            3 -> saveAnnotation(AnnotationType.BOOKMARK)
            4 -> { pageView.zoom = 1f; pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage() }
            5 -> { val image = pageView.image ?: return@setItems
                val crop = pageView.crop
                val aspect = if (pageView.rotation % 180 == 0) image.bitmap.height * crop.height() / (image.bitmap.width * crop.width())
                    else image.bitmap.width * crop.width() / (image.bitmap.height * crop.height())
                pageView.zoom = maxOf(1f, pageView.width * aspect / pageView.height).coerceAtMost(4f)
                pageView.panX = 0f; pageView.panY = 0f; renderCurrentPage()
            }
            6 -> { pageView.rotation = (pageView.rotation + 90) % 360; renderCurrentPage() }
            7 -> cropDialog()
            8 -> { autoCrop = !autoCrop; if (!autoCrop) pageView.crop = RectF(0f, 0f, 1f, 1f); renderCurrentPage() }
            9 -> askText("ניגודיות (0.5 עד 2.5)") { value -> value.toFloatOrNull()?.takeIf { it.isFinite() }?.let {
                pageView.contrast = it.coerceIn(0.5f, 2.5f); pageView.invalidate(); saveViewPosition()
            } }
            10 -> if (!eink.fullRefresh()) toast("בוצע רענון Android; רענון חומרת BOOX אינו זמין")
            11 -> finish()
            12 -> inputSettings()
        } }.show()
    }

    private fun cropDialog() {
        askText("חיתוך באחוזים: שמאל, עליון, ימין, תחתון (למשל 5,5,5,5)") { value ->
            val parts = value.split(',', ' ', ';').filter { it.isNotBlank() }.mapNotNull { it.toFloatOrNull() }
            if (parts.size != 4 || parts.any { it !in 0f..45f }) { toast("יש להזין ארבעה ערכים בין 0 ל-45"); return@askText }
            autoCrop = false
            pageView.crop = RectF(parts[0] / 100, parts[1] / 100, 1 - parts[2] / 100, 1 - parts[3] / 100)
            renderCurrentPage()
        }
    }

    private fun selectText(start: Int, end: Int) {
        activity()
        lifecycleScope.launch { runCatching {
            val selection = engine.selection(page, start, end)
            if (selection.quote.isBlank()) { toast("אין טקסט בנקודת הבחירה"); return@runCatching }
            val locator = viewPosition(selection.rectangles)
            AlertDialog.Builder(this@PdfReaderActivity).setTitle("טקסט שנבחר")
                .setMessage("${selection.quote.take(2000)}\n\nסדר התווים תלוי במיפוי הטקסט של ה-PDF. אם הסדר שגוי, לא ניתן לתקנו באופן ודאי במנוע זה")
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
            val busy = AlertDialog.Builder(this).setTitle("חיפוש במסמך").setMessage("סורק עמודים, עד 500 תוצאות ועד 100,000 תווים לעמוד. עמודים ללא שכבת טקסט אינם ניתנים לחיפוש")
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
