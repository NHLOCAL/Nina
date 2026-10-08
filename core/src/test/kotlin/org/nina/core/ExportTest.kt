package org.nina.core

import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ExportTest {
    @Test fun `report is offline escaped and dates use requested local zone`() {
        val book = Book(title = "<script>alert(1)</script>", author = "A&B", tags = listOf("<img>"))
        val snapshot = Snapshot(books = listOf(book), sessions = listOf(ReadingSession(bookId = book.id, deviceId = "A", startedAt = 0, endedAt = 60_000, activeMillis = 60_000)))
        val html = ReadingReport.html(snapshot, 0, ZoneId.of("Asia/Jerusalem"))
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertTrue(html.contains("A&amp;B"))
        assertTrue(html.contains("1970-01-01"))
        assertTrue(html.contains("Asia/Jerusalem"))
        assertFalse(html.contains("src=\"http"))
        assertFalse(html.contains("fetch("))
    }

    @Test fun `annotation exports escape untrusted text and omit tombstones`() {
        val book = Book(title = "Book")
        val note = Annotation(bookId = book.id, quote = "<img src=x>", note = "**not markup** &", locator = "unsafe\" onclick=\"run()")
        val snapshot = Snapshot(books = listOf(book), annotations = listOf(note, note.copy(id = Book().id, note = "deleted secret", deleted = true)))
        val html = AnnotationExport.html(snapshot)
        assertTrue(html.contains("&lt;img src=x&gt;"))
        assertFalse(html.contains("deleted secret"))
        assertFalse(html.contains("onclick=\"run()"))
        val markdown = AnnotationExport.markdown(snapshot)
        assertTrue(markdown.contains("\\*\\*not markup\\*\\*"))
        assertFalse(markdown.contains("deleted secret"))
    }
}
