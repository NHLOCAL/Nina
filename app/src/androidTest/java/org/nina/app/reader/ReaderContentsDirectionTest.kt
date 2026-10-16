package org.nina.app.reader

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.NinaApplication
import org.nina.app.TextReaderActivity
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.FileSource

@RunWith(AndroidJUnit4::class)
class ReaderContentsDirectionTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val repository get() = (context.applicationContext as NinaApplication).repository

    private fun <A : TrackedReaderActivity> awaitReaderReady(scenario: ActivityScenario<A>, field: String) {
        val deadline = SystemClock.uptimeMillis() + 20_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            scenario.onActivity { activity ->
                ready = activity.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(activity) != null
            }
            if (ready) return
            SystemClock.sleep(100)
        }
        fail("Reader contents were not ready within 20 seconds")
    }

    private fun <A : TrackedReaderActivity> openContents(scenario: ActivityScenario<A>) {
        scenario.onActivity { activity ->
            activity.javaClass.getDeclaredMethod("contentsDialog").apply { isAccessible = true }.invoke(activity)
        }
    }

    /** Every title is reachable and starts at the right edge, including English titles. */
    private fun assertContentsRows(expected: List<String>, current: String) {
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag("reader-contents").assertIsDisplayed() }.isSuccess }
        compose.onNodeWithText(current).performScrollTo().assertIsDisplayed()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "המיקום הנוכחי")).assertIsSelected()
        expected.forEach { title ->
            val node = compose.onNodeWithText(title).performScrollTo().assertIsDisplayed().fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            assertEquals("$title must keep its original order", title, layout.layoutInput.text.text)
            assertEquals("$title must start at the right edge", layout.size.width.toFloat(), layout.getLineRight(0), 2f)
        }
    }

    @Test fun epubContentsFirstOpeningUsesRtlAndKeepsOriginalMetadataTitle() {
        val file = File(context.cacheDir, "contents-direction.epub")
        instrumentation.context.assets.open("hebrew.epub").use { input -> file.outputStream().use { input.copyTo(it) } }
        val book = Book(title = "בדיקת כיוון תוכן EPUB", format = BookFormat.EPUB)
        runBlocking { repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString())) }
        val scenario = ActivityScenario.launch<EpubReaderActivity>(Intent(context, EpubReaderActivity::class.java).putExtra("bookId", book.id))
        try {
            awaitReaderReady(scenario, "navigator")
            openContents(scenario)
            assertContentsRows(listOf("פרק ראשון"), current = "פרק ראשון")
        } finally {
            scenario.close()
            runBlocking { repository.removeBook(book.id) }
            file.delete()
        }
    }

    @Test fun docxContentsAreRightAlignedBeforeAndAfterScrollingWithMixedTitles() {
        val headings = (0 until 32).map { if (it % 2 == 0) "פרק מספר $it" else "English chapter $it" }
        val file = File(context.cacheDir, "contents-direction.docx")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun entry(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            entry("[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
            entry("_rels/.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="document" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
            val body = headings.joinToString("") { title -> """<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>$title</w:t></w:r></w:p><w:p><w:r><w:t>פסקת קריאה עם תוכן בין הכותרות</w:t></w:r></w:p>""" }
            entry("word/document.xml", """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$body</w:body></w:document>""")
        }
        val book = Book(title = "בדיקת כיוון תוכן DOCX", format = BookFormat.DOCX)
        runBlocking { repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString())) }
        val scenario = ActivityScenario.launch<TextReaderActivity>(Intent(context, TextReaderActivity::class.java).putExtra("bookId", book.id))
        try {
            awaitReaderReady(scenario, "document")
            // The current section is resolved against the rendered text.
            compose.waitUntil(20_000) {
                var loaded = false
                scenario.onActivity { activity ->
                    loaded = (TextReaderActivity::class.java.getDeclaredField("domText").apply { isAccessible = true }.get(activity) as String).isNotEmpty()
                }
                loaded
            }
            openContents(scenario)
            assertContentsRows(headings, current = headings.first())
        } finally {
            scenario.close()
            runBlocking { repository.removeBook(book.id) }
            file.delete()
        }
    }
}
