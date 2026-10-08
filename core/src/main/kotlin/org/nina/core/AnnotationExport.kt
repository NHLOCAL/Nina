package org.nina.core

import java.time.Instant

object AnnotationExport {
    fun markdown(snapshot: Snapshot): String = markdown(snapshot.annotations, snapshot.books)
    fun html(snapshot: Snapshot): String = html(snapshot.annotations, snapshot.books)
    fun markdown(annotations: List<Annotation>, books: List<Book> = emptyList()): String {
        val titles = books.associate { it.id to it.title }
        return buildString {
            append("# מחברת הערות\n\n")
            visible(annotations).forEach { annotation ->
                append("## ").append(markdownEscape(titles[annotation.bookId] ?: annotation.bookId)).append('\n').append('\n')
                append("סוג: ").append(typeLabel(annotation.type)).append("  \n")
                append("מזהה: ").append(markdownEscape(annotation.id)).append("  \n")
                append("תאריך UTC: ").append(Instant.ofEpochMilli(annotation.createdAt)).append("  \n")
                append("גרסת תוכן: ").append(markdownEscape(annotation.contentVersion)).append('\n').append('\n')
                if (annotation.quote.isNotBlank()) annotation.quote.lineSequence().forEach { line ->
                    append("> ").append(markdownEscape(line)).append('\n')
                }
                if (annotation.quote.isNotBlank()) append('\n')
                if (annotation.note.isNotBlank()) append(markdownEscape(annotation.note)).append("\n\n")
                append("מיקום: ").append(markdownEscape(annotation.locator)).append("\n\n")
            }
        }
    }

    fun html(annotations: List<Annotation>, books: List<Book> = emptyList()): String {
        val titles = books.associate { it.id to it.title }
        val content = buildString {
            append("<h1>מחברת הערות</h1><p>הייצוא כולל סימניות, הדגשות והערות שלא נמחקו</p>")
            visible(annotations).forEach { annotation ->
                append("<article><h2>").append(htmlEscape(titles[annotation.bookId] ?: annotation.bookId)).append("</h2>")
                append("<p>").append(typeLabel(annotation.type)).append(" | ").append(Instant.ofEpochMilli(annotation.createdAt)).append(" UTC</p>")
                if (annotation.quote.isNotBlank()) append("<blockquote>").append(htmlEscape(annotation.quote)).append("</blockquote>")
                if (annotation.note.isNotBlank()) append("<p class=\"note\">").append(htmlEscape(annotation.note)).append("</p>")
                append("<details><summary>פרטי העוגן</summary><p>מזהה: ").append(htmlEscape(annotation.id))
                append("</p><p>גרסת תוכן: ").append(htmlEscape(annotation.contentVersion)).append("</p><p class=\"locator\">")
                append(htmlEscape(annotation.locator)).append("</p></details></article>")
            }
        }
        return htmlDocument("מחברת הערות", content)
    }

    private fun visible(annotations: List<Annotation>) = annotations.filterNot { it.deleted }.distinctBy { it.id }
        .sortedWith(compareBy({ it.bookId }, { it.createdAt }, { it.id }))
    private fun typeLabel(type: AnnotationType): String = when (type) {
        AnnotationType.BOOKMARK -> "סימנייה"
        AnnotationType.HIGHLIGHT -> "הדגשה"
        AnnotationType.NOTE -> "הערה"
    }
    private fun markdownEscape(value: String): String = buildString {
        value.forEach { character ->
            if (character in "\\`*_{}[]()#+-.!|>") append('\\')
            append(when (character) { '<' -> "&lt;"; '&' -> "&amp;"; else -> character.toString() })
        }
    }
}
