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

    @Test fun `report keeps long mixed direction labels intact without exposing annotations`() {
        val title = "ספר ארוך במיוחד עם כותרת עברית ומילים נוספות Nina Volume 2026 <private>"
        val author = "מחברת עברית עם שם ארוך מאוד A&B"
        val book = Book(title = title, author = author, tags = listOf("תגית <סודית>"))
        val session = ReadingSession(bookId = book.id, deviceId = "device", startedAt = 0, endedAt = 3_600_000, activeMillis = 3_600_000)
        val note = Annotation(bookId = book.id, quote = "PRIVATE QUOTE", note = "PRIVATE NOTE", locator = "private-locator")
        val html = ReadingReport.html(
            Snapshot(books = listOf(book), sessions = listOf(session), annotations = listOf(note)),
            0, ZoneId.of("UTC"), uiFont = byteArrayOf(1, 2, 3), uiFontLicense = "<b>license & details</b>",
        )

        assertTrue(html.contains("ספר ארוך במיוחד עם כותרת עברית ומילים נוספות Nina Volume 2026 &lt;private&gt;"))
        assertTrue(html.contains("מחברת עברית עם שם ארוך מאוד A&amp;B"))
        assertTrue(html.contains("תגית &lt;סודית&gt;"))
        assertTrue(Regex("<bdi[^>]*>ספר ארוך במיוחד עם כותרת עברית ומילים נוספות Nina Volume 2026 &lt;private&gt;</bdi>").containsMatchIn(html))
        assertFalse(html.contains("<private>"))
        assertFalse(html.contains("PRIVATE QUOTE"))
        assertFalse(html.contains("PRIVATE NOTE"))
        assertFalse(html.contains("private-locator"))
        assertTrue(html.contains("data:font/ttf;base64,AQID"))
        assertTrue(html.contains("&lt;b&gt;license &amp; details&lt;/b&gt;"))
        assertFalse(html.contains("<b>license & details</b>"))
        assertFalse(html.contains("src=\"http"))
        assertFalse(html.contains("fetch("))
        assertFalse(Regex("<svg[^>]*>[\\s\\S]*?<text[\\s>]", RegexOption.IGNORE_CASE).containsMatchIn(html))
    }

    @Test fun `report totals count latest duplicate session once and empty snapshot is finite`() {
        val book = Book(title = "ספר כפול")
        val original = ReadingSession(bookId = book.id, deviceId = "device", startedAt = 0, endedAt = 3_600_000, activeMillis = 3_600_000)
        val latest = original.copy(endedAt = 5_400_000, activeMillis = 5_400_000)
        val html = ReadingReport.html(Snapshot(books = listOf(book), sessions = listOf(original, latest)), 0, ZoneId.of("UTC"))
        assertTrue(html.contains("1.50"))
        assertFalse(html.contains("2.50"))
        assertTrue(html.contains("ספר כפול"))
        assertEquals(1, Regex("data-session-id=\"${Regex.escape(original.id)}\"").findAll(html).count())

        val empty = ReadingReport.html(Snapshot(), 0, ZoneId.of("UTC"))
        assertTrue(empty.contains("0.00"))
        assertFalse(empty.contains("NaN"))
        assertFalse(empty.contains("Infinity"))
        assertTrue(empty.contains("אין מפגשי קריאה"))
    }

    @Test fun `report exposes four keyboard operable period controls and matching panels`() {
        val html = ReadingReport.html(Snapshot(), 0, ZoneId.of("UTC"))
        val buttons = Regex("<button\\b[^>]*class=\"[^\"]*period-tab[^\"]*\"[^>]*>")
            .findAll(html).map { it.value }.toList()
        assertEquals(4, buttons.size)
        assertTrue(buttons.all { it.contains("data-period-button") })
        for (period in listOf("day", "week", "month", "year")) {
            assertTrue("Missing keyboard control for $period", buttons.any { it.contains("$period") })
            val panels = Regex("<section\\b[^>]*>").findAll(html).map { it.value }
            assertTrue("Missing panel for $period", panels.any { it.contains("id=\"period-$period\"") && it.contains("data-period=\"$period\"") && it.contains("period-panel") })
        }
        assertFalse(html.contains("<select id=\"period\""))
    }
}
