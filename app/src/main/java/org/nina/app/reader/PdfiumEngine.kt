package org.nina.app.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfPage
import io.legere.pdfiumandroid.PdfiumCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.nina.core.HebrewNormalizer
import kotlin.math.sqrt
import kotlin.coroutines.coroutineContext

data class PdfGlyph(val index: Int, val box: RectF)
data class PdfPageImage(val bitmap: Bitmap, val text: String, val glyphs: List<PdfGlyph>, val truncated: Boolean)
data class PdfSearchHit(val page: Int, val start: Int, val end: Int, val quote: String, val rectangles: List<RectF>)

/** One open native document, serial native operations, and bounded page bitmaps. */
class PdfiumEngine(private val context: Context) {
    private val mutex = Mutex()
    private var document: PdfDocument? = null
    var pageCount = 0
        private set

    suspend fun open(uri: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val descriptor = context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")
                ?: error("אין גישה לקובץ PDF")
            try { document = PdfiumCore(context).newDocument(descriptor) }
            catch (error: Throwable) { descriptor.close(); throw error }
            pageCount = document!!.getPageCount()
            require(pageCount > 0) { "אין עמודים בקובץ PDF" }
        }
    }

    suspend fun render(index: Int, viewportWidth: Int, zoom: Float): PdfPageImage = withContext(Dispatchers.IO) {
        mutex.withLock {
            val page = document?.openPage(index) ?: error("עמוד PDF לא זמין")
            page.use {
                val aspect = page.getPageHeightPoint().toFloat() / page.getPageWidthPoint().coerceAtLeast(1)
                var width = (viewportWidth.coerceAtLeast(400) * zoom.coerceIn(1f, 4f)).toInt().coerceIn(400, 2400)
                var height = (width * aspect).toInt().coerceAtLeast(1)
                val pixels = width.toLong() * height
                if (pixels > MAX_PIXELS || height > 4096) {
                    val factor = minOf(1.0, sqrt(MAX_PIXELS.toDouble() / pixels), 4096.0 / height)
                    width = (width * factor).toInt().coerceAtLeast(1)
                    height = (height * factor).toInt().coerceAtLeast(1)
                }
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    page.renderPageBitmap(bitmap, 0, 0, width, height, renderAnnot = true)
                    val layer = page.openTextPage().use { textPage ->
                        val nativeCount = textPage.textPageCountChars()
                        val count = nativeCount.coerceAtMost(MAX_CHARACTERS)
                        // Preserve native indices. Reversing Hebrew would break mixed text and boxes.
                        val text = buildString(count) { for (i in 0 until count) { if (i % 128 == 0) coroutineContext.ensureActive(); append(textPage.textPageGetUnicode(i)) } }
                        val glyphs = (0 until count).mapNotNull { i ->
                            textPage.textPageGetCharBox(i)?.let { box -> PdfGlyph(i, normalize(page, box)) }
                        }
                        Triple(text, glyphs, nativeCount > MAX_CHARACTERS)
                    }
                    coroutineContext.ensureActive()
                    PdfPageImage(bitmap, layer.first, layer.second, layer.third)
                } catch (error: Throwable) { bitmap.recycle(); throw error }
            }
        }
    }

    suspend fun selection(index: Int, start: Int, end: Int): PdfSearchHit = withContext(Dispatchers.IO) {
        mutex.withLock {
            val page = document?.openPage(index) ?: error("עמוד לא זמין")
            page.use { page.openTextPage().use { textPage ->
                val first = minOf(start, end).coerceAtLeast(0)
                val last = maxOf(start, end).coerceAtMost(textPage.textPageCountChars() - 1)
                val quote = buildString { for (i in first..last) append(textPage.textPageGetUnicode(i)) }
                val rectangles = (0 until textPage.textPageCountRects(first, last - first + 1))
                    .mapNotNull { textPage.textPageGetRect(it)?.let { box -> normalize(page, box) } }
                PdfSearchHit(index, first, last + 1, quote, rectangles)
            } }
        }
    }

    suspend fun search(query: String, ignoreMarks: Boolean): List<PdfSearchHit> = withContext(Dispatchers.IO) {
        val results = mutableListOf<PdfSearchHit>()
        for (index in 0 until pageCount) {
            coroutineContext.ensureActive()
            mutex.withLock {
                val page = document?.openPage(index) ?: return@withLock
                page.use { page.openTextPage().use { textPage ->
                    val count = textPage.textPageCountChars().coerceAtMost(MAX_CHARACTERS)
                    val text = buildString(count) { for (i in 0 until count) { if (i % 128 == 0) coroutineContext.ensureActive(); append(textPage.textPageGetUnicode(i)) } }
                    for (match in HebrewNormalizer.findAll(text, query, ignoreMarks)) {
                        if (results.size >= 500) break
                        val rectangles = (0 until textPage.textPageCountRects(match.start, match.endExclusive - match.start))
                            .mapNotNull { textPage.textPageGetRect(it)?.let { box -> normalize(page, box) } }
                        results += PdfSearchHit(index, match.start, match.endExclusive,
                            text.substring(maxOf(0, match.start - 30), minOf(text.length, match.endExclusive + 30)), rectangles)
                    }
                } }
            }
            if (results.size >= 500) break
        }
        results
    }

    suspend fun close() = withContext(Dispatchers.IO) { mutex.withLock { document?.close(); document = null } }

    private fun normalize(page: PdfPage, box: RectF): RectF {
        val rect = page.mapRectToDevice(0, 0, 10_000, 10_000, 0, box)
        return RectF(minOf(rect.left, rect.right) / 10_000f, minOf(rect.top, rect.bottom) / 10_000f,
            maxOf(rect.left, rect.right) / 10_000f, maxOf(rect.top, rect.bottom) / 10_000f)
    }

    companion object { const val MAX_PIXELS = 4_000_000L; const val MAX_CHARACTERS = 100_000 }
}
