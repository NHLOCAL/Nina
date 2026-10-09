package org.nina.core

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** A read-only view of the directories represented by saved book sources. */
data class LibraryFolder(
    val id: String,
    val name: String,
    val parentId: String?,
    val path: String,
    val bookIds: Set<String>,
    val descendantBookIds: Set<String>,
)

fun libraryFolders(books: List<Book>, sources: List<FileSource>): List<LibraryFolder> {
    val visibleBooks = books.filterNot { it.hidden }
    val sourcesByBook = sources.groupBy { it.bookId }
    val folders = linkedMapOf<String, MutableFolder>()
    for (book in visibleBooks) {
        val locations = sourcesByBook[book.id].orEmpty().map { sourceFolder(it.uri) }
            .ifEmpty { listOf(addedBooks) }.distinct()
        for (location in locations) {
            var parentId: String? = null
            val names = listOf(location.storageName) + location.directories
            for (depth in names.indices) {
                val id = location.storageId + location.directories.take(depth).joinToString("/", prefix = if (depth == 0) "" else "/")
                val folder = folders.getOrPut(id) { MutableFolder(id, names[depth], parentId, names.take(depth + 1).joinToString(" / ")) }
                folder.descendantBookIds += book.id
                if (depth == names.lastIndex) folder.bookIds += book.id
                parentId = id
            }
        }
    }
    return folders.values.map { LibraryFolder(it.id, it.name, it.parentId, it.path, it.bookIds.toSet(), it.descendantBookIds.toSet()) }
}

private data class SourceFolder(val storageId: String, val storageName: String, val directories: List<String>)
private val addedBooks = SourceFolder("added", "ספרים שנוספו", emptyList())
private class MutableFolder(val id: String, val name: String, val parentId: String?, val path: String) {
    val bookIds = linkedSetOf<String>()
    val descendantBookIds = linkedSetOf<String>()
}

private fun sourceFolder(value: String): SourceFolder = runCatching {
    val uri = URI(value)
    when (uri.scheme?.lowercase()) {
        "file" -> fileFolder(uri.path.orEmpty())
        "content" -> {
            val encodedId = uri.rawPath.orEmpty().substringAfter("/document/", "")
            val documentId = URLDecoder.decode(encodedId.replace("+", "%2B"), StandardCharsets.UTF_8.name())
            when {
                documentId.startsWith("raw:/") -> fileFolder(documentId.removePrefix("raw:"))
                uri.host == "com.android.externalstorage.documents" && ':' in documentId -> {
                    val storage = documentId.substringBefore(':')
                    storageFolder(storage, documentId.substringAfter(':').split('/').filter { it.isNotEmpty() }.dropLast(1))
                }
                else -> addedBooks
            }
        }
        else -> addedBooks
    }
}.getOrDefault(addedBooks)

private fun storageFolder(storage: String, directories: List<String>) = SourceFolder(
    "storage:$storage", if (storage == "primary") "אחסון פנימי" else "אחסון $storage", directories)

private fun fileFolder(path: String): SourceFolder {
    val segments = path.split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return addedBooks
    val directories = segments.dropLast(1)
    return when {
        directories.take(3) == listOf("storage", "emulated", "0") -> storageFolder("primary", directories.drop(3))
        directories.take(3) == listOf("storage", "self", "primary") -> storageFolder("primary", directories.drop(3))
        directories.firstOrNull() == "sdcard" -> storageFolder("primary", directories.drop(1))
        directories.size >= 2 && directories.first() == "storage" -> storageFolder(directories[1], directories.drop(2))
        directories.firstOrNull() == "data" -> addedBooks
        segments.first().endsWith(':') -> SourceFolder("file:${segments.first()}", segments.first(), directories.drop(1))
        else -> SourceFolder("file:/", "קבצים מקומיים", directories)
    }
}
