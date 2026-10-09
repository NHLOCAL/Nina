@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package org.nina.app.reader

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.GeneralClickAction
import androidx.test.espresso.action.Press
import androidx.test.espresso.action.Tap
import androidx.test.espresso.action.ViewActions.pressKey
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.hamcrest.Matcher
import org.json.JSONObject
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.NinaApplication
import org.nina.app.TextReaderActivity
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.FileSource
import org.readium.r2.navigator.epub.EpubNavigatorFragment

/** Exercise real window input, including Readium's WebView bridge, and verify native and saved locations. */
@RunWith(AndroidJUnit4::class)
class ReaderInputTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val repository get() = (context.applicationContext as NinaApplication).repository
    private data class Direction(val globalRightAdvances: Boolean, val bookRightAdvances: Boolean?) {
        val rightAdvances get() = bookRightAdvances ?: globalRightAdvances
    }
    private data class Position(val native: Double, val saved: Double)

    private fun children(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(children(view.getChildAt(index)))
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 20_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(25)
        }
        fail(message)
    }

    private fun fixture(format: BookFormat): File {
        val name = when (format) { BookFormat.PDF -> "hebrew-text.pdf"; BookFormat.EPUB -> "hebrew.epub"; else -> "hebrew-input.txt" }
        return File(context.cacheDir, "native-input-$name").also { file ->
            if (format == BookFormat.PDF) {
                val pdf = PdfDocument()
                try {
                    for (index in 1..4) {
                        val page = pdf.startPage(PdfDocument.PageInfo.Builder(600, 800, index).create())
                        page.canvas.drawText("Nina input fixture page $index", 40f, 70f, Paint().apply { textSize = 24f })
                        pdf.finishPage(page)
                    }
                    file.outputStream().use(pdf::writeTo)
                } finally { pdf.close() }
            } else if (format == BookFormat.TXT) file.writeText((1..140).joinToString("\n\n") { "פסקה $it: קוראים ספר בעברית ובאנגלית. Nina reading input test." }, Charsets.UTF_8)
            else instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
        }
    }

    private fun <A : TrackedReaderActivity> position(book: Book, scenario: ActivityScenario<A>): Position {
        var native = -1.0
        scenario.onActivity { activity ->
            native = when (activity) {
                is PdfReaderActivity -> PdfReaderActivity::class.java.getDeclaredField("page").apply { isAccessible = true }.getInt(activity).toDouble()
                is EpubReaderActivity -> (activity.supportFragmentManager.findFragmentByTag("epub") as? EpubNavigatorFragment)
                    ?.currentLocator?.value?.locations?.let { it.totalProgression ?: it.progression } ?: -1.0
                else -> children(activity.window.decorView).filterIsInstance<WebView>().firstOrNull()?.scrollY?.toDouble() ?: -1.0
            }
        }
        val stored = runBlocking { repository.position(book.id) }
        val saved = if (book.format == BookFormat.PDF) stored?.locator?.let { JSONObject(it).optInt("page", -1).toDouble() } ?: -1.0
            else stored?.progression ?: -1.0
        return Position(native, saved)
    }

    private fun <A : TrackedReaderActivity> awaitReady(book: Book, scenario: ActivityScenario<A>) {
        val webReady = AtomicBoolean(false)
        val epubProbePending = AtomicBoolean(false)
        await("Reader did not finish loading its native view") {
            var rendered = false
            scenario.onActivity { activity ->
                if (activity is PdfReaderActivity) {
                    rendered = children(activity.window.decorView).filterIsInstance<PdfPageView>().any { it.image != null }
                } else if (activity is EpubReaderActivity) {
                    val nav = activity.supportFragmentManager.findFragmentByTag("epub") as? EpubNavigatorFragment
                    if (nav != null && epubProbePending.compareAndSet(false, true)) activity.lifecycleScope.launch {
                        webReady.set(nav.evaluateJavascript("document.readyState==='complete' && document.fonts.status==='loaded'") == "true")
                        epubProbePending.set(false)
                    }
                    rendered = webReady.get()
                } else {
                    children(activity.window.decorView).filterIsInstance<WebView>().firstOrNull { web ->
                        val visible = Rect()
                        web.getGlobalVisibleRect(visible) && visible.width() > 0 && visible.height() > 0
                    }?.evaluateJavascript("document.readyState==='complete' && document.fonts.status==='loaded'") { result ->
                        webReady.set(result == "true")
                    }
                    rendered = webReady.get()
                }
            }
            val current = position(book, scenario)
            rendered && current.native >= 0.0 && current.saved >= 0.0
        }
    }

    private fun tapSide(reader: Matcher<View>, right: Boolean) {
        onView(reader).perform(GeneralClickAction(Tap.SINGLE, { view ->
            val origin = IntArray(2)
            view.getLocationOnScreen(origin)
            floatArrayOf(origin[0] + view.width * if (right) .9f else .1f, origin[1] + view.height * .5f)
        }, Press.FINGER))
    }

    private fun <A : TrackedReaderActivity> assertMove(book: Book, scenario: ActivityScenario<A>, forward: Boolean, action: () -> Unit) {
        val before = position(book, scenario)
        action()
        await("Physical input must ${if (forward) "advance" else "return"} both the native and saved reading location") {
            val after = position(book, scenario)
            if (book.format == BookFormat.PDF) {
                val delta = if (forward) 1.0 else -1.0
                after.native == before.native + delta && after.saved == before.saved + delta
            } else if (forward) after.native > before.native + .00001 && after.saved > before.saved + .00001
            else after.native < before.native - .00001 && after.saved < before.saved - .00001
        }
    }

    private fun <A : TrackedReaderActivity> checkDirections(format: BookFormat, activityClass: Class<A>, reader: Matcher<View>) {
        val original = runBlocking { repository.snapshot().settings }
        val preferences = context.getSharedPreferences("reader_inputs", Context.MODE_PRIVATE)
        val keys = listOf("key_${KeyEvent.KEYCODE_DPAD_LEFT}", "key_${KeyEvent.KEYCODE_DPAD_RIGHT}")
        val originalKeys = keys.associateWith { preferences.getString(it, null) }
        val originalEdge = preferences.getInt("edge_percent", 25)
        val hadEdge = preferences.contains("edge_percent")
        val file = fixture(format)
        try {
            preferences.edit().apply { keys.forEach { remove(it) }; putInt("edge_percent", 25) }.commit()
            for (direction in listOf(Direction(false, null), Direction(false, true), Direction(true, false))) {
                runBlocking {
                    repository.updateSettings(original.copy(turnRightAdvances = direction.globalRightAdvances, continuousScroll = false))
                    withTimeout(5_000) { repository.settings.first { it.turnRightAdvances == direction.globalRightAdvances && !it.continuousScroll } }
                }
                val book = Book(title = "Native reading input test", format = format, turnRightAdvances = direction.bookRightAdvances)
                runBlocking { repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString(), available = true)) }
                val scenario = ActivityScenario.launch<A>(Intent(context, activityClass).putExtra("bookId", book.id))
                try {
                    awaitReady(book, scenario)
                    assertMove(book, scenario, true) { tapSide(reader, direction.rightAdvances) }
                    assertMove(book, scenario, false) { tapSide(reader, !direction.rightAdvances) }
                    val nextKey = if (direction.rightAdvances) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    val previousKey = if (direction.rightAdvances) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                    assertMove(book, scenario, true) { onView(reader).perform(pressKey(nextKey)) }
                    if (format == BookFormat.PDF) {
                        // The first arrow leaves touch mode; the next has a normal down/up pair.
                        // Four pages keep a duplicated turn away from the end-page clamp.
                        assertMove(book, scenario, true) { onView(reader).perform(pressKey(nextKey)) }
                        assertMove(book, scenario, false) { onView(reader).perform(pressKey(previousKey)) }
                    }
                    assertMove(book, scenario, false) { onView(reader).perform(pressKey(previousKey)) }
                } finally {
                    scenario.close()
                    runBlocking { repository.removeBook(book.id) }
                }
            }
        } finally {
            runBlocking { repository.updateSettings(original) }
            preferences.edit().apply {
                originalKeys.forEach { (key, value) -> if (value == null) remove(key) else putString(key, value) }
                if (hadEdge) putInt("edge_percent", originalEdge) else remove("edge_percent")
            }.commit()
            file.delete()
        }
    }

    @Test fun pdfPhysicalSideTapsAndArrowKeysRespectGlobalAndBookDirections() =
        checkDirections(BookFormat.PDF, PdfReaderActivity::class.java, isAssignableFrom(PdfPageView::class.java))

    @Test fun epubPhysicalSideTapsAndArrowKeysRespectGlobalAndBookDirections() =
        checkDirections(BookFormat.EPUB, EpubReaderActivity::class.java, withId(0x4e494e41))

    @Test fun txtPhysicalSideTapsAndArrowKeysRespectGlobalAndBookDirections() =
        checkDirections(BookFormat.TXT, TextReaderActivity::class.java, isAssignableFrom(WebView::class.java))
}
