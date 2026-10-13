package org.nina.app.reader

import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.NinaApplication
import org.nina.app.TextReaderActivity
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.FileSource

@RunWith(AndroidJUnit4::class)
class ReaderStatusBarTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val repository get() = (context.applicationContext as NinaApplication).repository
    private fun children(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(children(view.getChildAt(index)))
    }
    private fun await(condition: () -> Boolean) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 15_000
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            Thread.sleep(100)
        }
        fail("Reading status did not reach the expected state")
    }
    private fun add(file: File, format: BookFormat): Book = runBlocking {
        val book = Book(title = "ספר בדיקת סרגל", format = format)
        repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString()))
        book
    }
    private fun fixture(name: String) = File(context.cacheDir, "status-$name").also { file ->
        instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
    }

    @Test fun pdfStatusUpdatesAfterPagingAndRecreationWithoutCoveringThePage() {
        val file = fixture("hebrew-text.pdf")
        val book = add(file, BookFormat.PDF)
        val scenario = ActivityScenario.launch<PdfReaderActivity>(Intent(context, PdfReaderActivity::class.java).putExtra("bookId", book.id))
        fun checkPosition(position: String) = await {
            var found = false
            scenario.onActivity { activity ->
                val views = children(activity.window.decorView).toList()
                val label = views.filterIsInstance<TextView>().firstOrNull { it.contentDescription == "מיקום הקריאה: $position" }
                val page = views.filterIsInstance<PdfPageView>().firstOrNull()
                if (label != null && page?.image != null) {
                    val labelPoint = IntArray(2); val pagePoint = IntArray(2)
                    label.getLocationOnScreen(labelPoint); page.getLocationOnScreen(pagePoint)
                    assertTrue("The status must be outside the reading viewport", pagePoint[1] + page.height <= labelPoint[1])
                    assertTrue(label.isShown)
                    found = true
                }
            }
            found
        }
        try {
            checkPosition("1 / 2")
            scenario.onActivity { it.window.callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PAGE_DOWN)) }
            checkPosition("2 / 2")
            scenario.recreate()
            checkPosition("2 / 2")
        } finally { scenario.close(); runBlocking { repository.removeBook(book.id) }; file.delete() }
    }

    @Test fun epubStatusShowsRealChapterAndPercentAfterRecreation() {
        val file = fixture("hebrew.epub")
        val book = add(file, BookFormat.EPUB)
        val scenario = ActivityScenario.launch<EpubReaderActivity>(Intent(context, EpubReaderActivity::class.java).putExtra("bookId", book.id))
        fun check() = await {
            var found = false
            scenario.onActivity { activity ->
                val labels = children(activity.window.decorView).filterIsInstance<TextView>().toList()
                found = labels.any { it.isShown && it.contentDescription?.startsWith("פרק: ") == true && it.text.isNotBlank() } &&
                    labels.any { it.isShown && it.contentDescription?.startsWith("מיקום הקריאה: ") == true && it.text.endsWith("%") }
            }
            found
        }
        try { check(); scenario.recreate(); check() }
        finally { scenario.close(); runBlocking { repository.removeBook(book.id) }; file.delete() }
    }

    @Test fun docxStatusTracksActualHeadingsAndKeepsTheChapterAfterRecreation() {
        val file = File(context.cacheDir, "status-chapters.docx")
        val paragraphs = (1..40).joinToString("") { "<w:p><w:r><w:t>פסקה $it. קוראים בנחת ושומרים על מקום הקריאה</w:t></w:r></w:p>" }
        val xml = """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>פרק ראשון</w:t></w:r></w:p>$paragraphs<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>פרק שני</w:t></w:r></w:p>$paragraphs</w:body></w:document>"""
        ZipOutputStream(file.outputStream()).use { zip -> zip.putNextEntry(ZipEntry("word/document.xml")); zip.write(xml.toByteArray(Charsets.UTF_8)); zip.closeEntry() }
        val book = add(file, BookFormat.DOCX)
        val scenario = ActivityScenario.launch<TextReaderActivity>(Intent(context, TextReaderActivity::class.java).putExtra("bookId", book.id))
        fun check(chapter: String) = await {
            var found = false
            scenario.onActivity { activity -> found = children(activity.window.decorView).filterIsInstance<TextView>()
                .any { it.isShown && it.contentDescription == "פרק: $chapter" } }
            found
        }
        try {
            check("פרק ראשון")
            scenario.onActivity { activity -> children(activity.window.decorView).filterIsInstance<WebView>().first()
                .evaluateJavascript("window.scrollTo(0,document.querySelectorAll('h1')[1].getBoundingClientRect().top+window.scrollY-24)", null) }
            check("פרק שני")
            await { runBlocking { repository.position(book.id) }?.progression?.let { it > .3 } == true }
            scenario.recreate()
            check("פרק שני")
        } finally { scenario.close(); runBlocking { repository.removeBook(book.id) }; file.delete() }
    }
}
