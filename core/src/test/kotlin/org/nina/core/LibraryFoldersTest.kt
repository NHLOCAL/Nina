package org.nina.core

import org.junit.Assert.*
import org.junit.Test

class LibraryFoldersTest {
    private val first = Book(id = "first", title = "ראשון")
    private val second = Book(id = "second", title = "שני")
    private fun source(book: Book, uri: String, available: Boolean = true) = FileSource(bookId = book.id, uri = uri, available = available)

    @Test fun `SAF sources form real storage directories and decode Hebrew without corrupting plus signs`() {
        val folders = libraryFolders(listOf(first), listOf(source(first,
            "content://com.android.externalstorage.documents/tree/primary%3ABooks/document/primary%3ABooks%2F%D7%A2%D7%91%D7%A8%D7%99%D7%AA%2BAI%2Fbook.epub")))
        val storage = folders.single { it.parentId == null }
        assertEquals("אחסון פנימי", storage.name)
        val books = folders.single { it.parentId == storage.id }
        assertEquals("Books", books.name)
        val hebrew = folders.single { it.parentId == books.id }
        assertEquals("עברית+AI", hebrew.name)
        assertEquals(setOf("first"), hebrew.bookIds)
        assertEquals(setOf("first"), storage.descendantBookIds)
        assertEquals("אחסון פנימי / Books / עברית+AI", hebrew.path)
    }

    @Test fun `file and SAF paths group in the same folder while duplicates count once`() {
        val folders = libraryFolders(listOf(first, second), listOf(
            source(first, "file:///storage/emulated/0/Books/first.pdf"),
            source(first, "content://com.android.externalstorage.documents/document/primary%3ABooks%2Ffirst.pdf"),
            source(second, "content://com.android.externalstorage.documents/document/primary%3ABooks%2Fsecond.epub")))
        val books = folders.single { it.name == "Books" }
        assertEquals(setOf("first", "second"), books.bookIds)
        assertEquals(2, folders.single { it.parentId == null }.descendantBookIds.size)
    }

    @Test fun `a book in several folders remains discoverable in each without inflating parent counts`() {
        val folders = libraryFolders(listOf(first), listOf(
            source(first, "file:///storage/emulated/0/Books/A/one.pdf"),
            source(first, "file:///storage/emulated/0/Books/A/copy.pdf"),
            source(first, "file:///storage/emulated/0/Books/B/one.pdf", available = false)))
        assertEquals(setOf("first"), folders.single { it.name == "A" }.bookIds)
        assertEquals(setOf("first"), folders.single { it.name == "B" }.bookIds)
        assertEquals(1, folders.single { it.name == "Books" }.descendantBookIds.size)
    }

    @Test fun `opaque providers missing sources and invalid URIs have an explicit fallback instead of disappearing`() {
        val third = Book(id = "third")
        val fourth = Book(id = "fourth")
        val folders = libraryFolders(listOf(first, second, third, fourth), listOf(
            source(first, "content://com.android.providers.downloads.documents/document/msf%3A123"),
            source(second, "content://drive/document/opaque"),
            source(third, "not a URI")))
        val added = folders.single()
        assertEquals("ספרים שנוספו", added.name)
        assertNull(added.parentId)
        assertEquals(setOf("first", "second", "third", "fourth"), added.bookIds)
    }

    @Test fun `SD card storage stays separate and raw Downloads sources resolve to their actual directory`() {
        val folders = libraryFolders(listOf(first, second), listOf(
            source(first, "content://com.android.externalstorage.documents/document/1234-ABCD%3ABooks%2Ffirst.pdf"),
            source(second, "content://com.android.providers.downloads.documents/document/raw%3A%2Fstorage%2Femulated%2F0%2FDownload%2Fsecond.epub")))
        assertEquals(2, folders.count { it.parentId == null })
        assertEquals(setOf("first"), folders.single { it.name == "Books" }.bookIds)
        assertEquals(setOf("second"), folders.single { it.name == "Download" }.bookIds)
        assertEquals("אחסון 1234-ABCD / Books", folders.single { it.name == "Books" }.path)
    }

    @Test fun `hidden books and orphan sources do not create visible folders`() {
        val hidden = first.copy(hidden = true)
        val folders = libraryFolders(listOf(hidden, second), listOf(
            source(hidden, "file:///storage/emulated/0/Hidden/book.pdf"),
            FileSource(bookId = "orphan", uri = "file:///storage/emulated/0/Orphan/book.pdf")))
        assertEquals(setOf("second"), folders.single().bookIds)
        assertEquals("ספרים שנוספו", folders.single().name)
    }
}
