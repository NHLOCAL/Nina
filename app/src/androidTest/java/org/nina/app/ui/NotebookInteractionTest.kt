package org.nina.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.core.Annotation
import org.nina.core.AnnotationType
import org.nina.core.Book
import org.nina.core.Snapshot

@RunWith(AndroidJUnit4::class)
class NotebookInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val books = (1..14).map { Book(id = "book-$it", title = "ספר $it") }
    private val notes = books.mapIndexed { index, book ->
        Annotation(id = "note-${index + 1}", bookId = book.id, type = AnnotationType.HIGHLIGHT,
            quote = "ציטוט מסומן ${index + 1}", locator = "saved-location-${index + 1}", updatedAt = index.toLong())
    }

    private fun notebook(fontScale: Float = 1f, compactHeight: Boolean = false, onOpen: (Book, Annotation) -> Unit = { _, _ -> }, onExport: (String) -> Unit = {}) {
        compose.setContent {
            NinaTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale), LocalCompactHeight provides compactHeight) {
                    Column(if (compactHeight) Modifier.size(width = 640.dp, height = 216.dp) else Modifier.width(360.dp).fillMaxSize()) {
                        NotebookScreen(Snapshot(books = books, annotations = notes), onOpen = onOpen, onSave = {}, onExport = onExport)
                    }
                }
            }
        }
    }

    private fun chooseBook(title: String) {
        compose.onNodeWithContentDescription("סינון לפי ספר").performClick()
        compose.onNodeWithContentDescription("חיפוש ברשימה").performTextInput(title)
        compose.onNodeWithContentDescription(title).assertHeightIsAtLeast(48.dp).performClick()
    }

    @Test fun searchableBookPickerWorksAtLargeTextAndOpensTheSavedLocation() {
        var opened: Annotation? = null
        notebook(fontScale = 2f, onOpen = { _, annotation -> opened = annotation })
        compose.onNodeWithContentDescription("סינון לפי ספר").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        chooseBook("ספר 12")
        compose.onNodeWithText("פריט שמור אחד").assertIsDisplayed()
        compose.onNodeWithText("ציטוט מסומן 12").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("למיקום בספר").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("saved-location-12", opened?.locator) }
        compose.onNodeWithContentDescription("סינון לפי ספר").performClick()
        compose.onNodeWithContentDescription("חיפוש ברשימה").performTextInput("ספר 12")
        compose.onNodeWithContentDescription("ספר 12").assertIsSelected()
    }

    @Test fun clearingSearchPreservesTheBookFilterAndExportStillIncludesTheWholeNotebook() {
        var exported: String? = null
        notebook(onExport = { exported = it })
        chooseBook("ספר 12")
        compose.onNode(hasSetTextAction()).performTextInput("ביטוי שאינו קיים")
        compose.onNodeWithText("לא נמצאו הערות").assertIsDisplayed()
        compose.onNodeWithContentDescription("ניקוי חיפוש במחברת").performClick()
        compose.onNodeWithText("פריט שמור אחד").assertIsDisplayed()
        compose.onNodeWithText("ציטוט מסומן 12").assertIsDisplayed()
        compose.onNodeWithContentDescription("ייצוא מחברת").performClick()
        compose.onNode(hasText("את כל 14", substring = true)).assertIsDisplayed()
        compose.onNodeWithText("HTML").performClick()
        compose.runOnIdle { assertEquals("notes-html", exported) }
    }

    @Test fun landscapeWithLargeTextRetainsScrollableNotesAndBookFiltering() {
        var opened: Annotation? = null
        notebook(fontScale = 2f, compactHeight = true, onOpen = { _, annotation -> opened = annotation })
        compose.onNodeWithText("ספר 14").assertIsDisplayed()
        compose.onNodeWithContentDescription("כלי המחברת").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithContentDescription("סינון לפי ספר").performScrollTo().performClick()
        compose.onNodeWithContentDescription("חיפוש ברשימה").performTextInput("ספר 12")
        compose.onNodeWithContentDescription("ספר 12").performClick()
        compose.onNodeWithText("ציטוט מסומן 12").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("למיקום בספר").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("saved-location-12", opened?.locator) }
    }
}
