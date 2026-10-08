package org.nina.app.reader

import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.NinaApplication
import org.nina.core.Book
import org.nina.core.AnnotationType
import org.nina.core.BookFormat
import org.nina.core.FileSource
import org.readium.r2.navigator.epub.EpubNavigatorFragment

@RunWith(AndroidJUnit4::class)
class ReaderActivityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val repository get() = (context.applicationContext as NinaApplication).repository

    private fun sample(name: String, format: BookFormat): Pair<Book, File> = runBlocking {
        val file = File(context.cacheDir, "reader-activity-$name")
        instrumentation.context.assets.open(name).use { input -> file.outputStream().use { output -> input.copyTo(output) } }
        val book = Book(title = "Reader activity test", format = format, contentVersion = "original-test")
        repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString(), available = true))
        book to file
    }

    private fun children(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(children(view.getChildAt(index)))
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 15_000
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            Thread.sleep(100)
        }
        fail("Reader condition was not met within 15 seconds")
    }

    @Test fun epubActivityRendersNavigatesAndRestoresAfterRecreation() {
        val (book, file) = sample("hebrew.epub", BookFormat.EPUB)
        val scenario = ActivityScenario.launch<EpubReaderActivity>(Intent(context, EpubReaderActivity::class.java).putExtra("bookId", book.id))
        try {
            val text = AtomicReference("")
            awaitCondition {
                scenario.onActivity { activity ->
                    val nav = activity.supportFragmentManager.findFragmentByTag("epub") as? EpubNavigatorFragment
                    nav?.view?.let { root -> children(root).filterIsInstance<WebView>().forEach { web ->
                        web.evaluateJavascript("(document.body && document.body.innerText) || ''") { value ->
                            val body = runCatching { JSONArray("[$value]").getString(0) }.getOrDefault("")
                            if (body.contains("שלום") && body.contains("Nina 123")) text.set(body)
                        }
                    } }
                }
                text.get().contains("שלום")
            }
            val start = AtomicReference(0.0)
            scenario.onActivity { activity ->
                val nav = activity.supportFragmentManager.findFragmentByTag("epub") as EpubNavigatorFragment
                start.set(nav.currentLocator.value.locations.totalProgression ?: nav.currentLocator.value.locations.progression ?: 0.0)
                assertTrue(nav.goForward(animated = false))
            }
            val advanced = AtomicReference("")
            awaitCondition {
                scenario.onActivity { activity ->
                    val nav = activity.supportFragmentManager.findFragmentByTag("epub") as EpubNavigatorFragment
                    advanced.set(nav.currentLocator.value.toJSON().toString())
                }
                val position = JSONObject(advanced.get()).optJSONObject("locations") ?: return@awaitCondition false
                position.optDouble("totalProgression", position.optDouble("progression", 0.0)) > start.get() + 0.00001
            }
            scenario.recreate()
            awaitCondition {
                var restored = false
                scenario.onActivity { activity ->
                    val nav = activity.supportFragmentManager.findFragmentByTag("epub") as? EpubNavigatorFragment
                    restored = nav?.currentLocator?.value?.toJSON()?.toString() == advanced.get()
                }
                restored
            }
        } finally {
            scenario.close()
            runBlocking { repository.removeBook(book.id) }
            file.delete()
        }
    }

    @Test fun pdfActivityDisplaysARealBitmapAndStoresRestorableViewState() {
        val (book, file) = sample("hebrew-text.pdf", BookFormat.PDF)
        val scenario = ActivityScenario.launch<PdfReaderActivity>(Intent(context, PdfReaderActivity::class.java).putExtra("bookId", book.id))
        try {
            awaitCondition {
                var rendered = false
                scenario.onActivity { activity ->
                    rendered = children(activity.window.decorView).filterIsInstance<PdfPageView>().any { it.image?.text?.contains("Nina 123") == true }
                }
                rendered
            }
            scenario.onActivity { activity ->
                val view = children(activity.window.decorView).filterIsInstance<PdfPageView>().first()
                view.rotation = 90
                view.zoom = 2f
                view.crop = android.graphics.RectF(0.1f, 0.1f, 0.9f, 0.9f)
                view.onViewChanged?.invoke()
            }
            val nativeBox = AtomicReference<android.graphics.RectF>()
            scenario.onActivity { activity ->
                nativeBox.set(children(activity.window.decorView).filterIsInstance<PdfPageView>().first().image!!.glyphs.first().box)
            }
            runBlocking {
                val box = nativeBox.get()
                repository.addAnnotation(book.id, AnnotationType.HIGHLIGHT, "N", "", JSONObject()
                    .put("format", "PDF").put("page", 0).put("rectangles", JSONArray().put(JSONArray(listOf(box.left, box.top, box.right, box.bottom)))).toString())
            }
            scenario.recreate()
            awaitCondition {
                var restored = false
                scenario.onActivity { activity ->
                    restored = children(activity.window.decorView).filterIsInstance<PdfPageView>().any {
                        it.image != null && it.rotation == 90 && it.zoom == 2f && it.crop == android.graphics.RectF(0.1f, 0.1f, 0.9f, 0.9f) && it.highlights.contains(nativeBox.get())
                    }
                }
                restored
            }
        } finally {
            scenario.close()
            runBlocking { repository.removeBook(book.id) }
            file.delete()
        }
    }
}
