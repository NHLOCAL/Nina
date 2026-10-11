package org.nina.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.FileSource
import org.nina.core.ReadingStatus
import org.nina.core.Snapshot

@RunWith(AndroidJUnit4::class)
class LibraryInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val pdf = Book(id = "71f114a2-a54a-4c80-884d-8e30f51d71cb", title = "ספר בדיקה", format = BookFormat.PDF)
    private val epub = Book(id = "fd732af4-84ed-4e15-aa16-87e802248e89", title = "ספר נוסף", format = BookFormat.EPUB, status = ReadingStatus.READING)

    private fun library(compact: Boolean = false, onSave: (Book) -> Unit = {}, onRemove: (Book) -> Unit = {},
        snapshot: Snapshot = Snapshot(books = listOf(pdf, epub)), onOpen: (Book) -> Unit = {}) {
        compose.setContent {
            NinaTheme {
                CompositionLocalProvider(LocalCompactHeight provides compact) {
                    Column(Modifier.width(360.dp).fillMaxSize()) {
                        LibraryScreen(snapshot, onOpen = onOpen, onDetails = {}, onAdd = {}, search = { emptySet() }, onSave = onSave, onRemove = onRemove)
                    }
                }
            }
        }
    }

    private fun filter(title: String) = compose.onNode(hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))

    private fun openFilters() = compose.onNode(hasContentDescription("סינון:", substring = true) and hasClickAction()).performClick()
    private fun closeFilters() = compose.onNodeWithText("סיום").performClick()
    private fun chooseView(name: String) {
        compose.onNode(hasContentDescription("תצוגה:", substring = true) and hasClickAction()).performClick()
        compose.onNodeWithContentDescription("תצוגת $name").performClick()
        compose.onNodeWithContentDescription("תצוגה: $name").assertIsDisplayed()
    }

    @Test fun activeFormatAndReadingStatusRemainIndependentAndFilterBooks() {
        library()
        openFilters()
        filter("כל המצבים").assertIsSelected()
        filter("PDF").performScrollTo().performClick().assertIsSelected()
        closeFilters()
        compose.onNodeWithText(pdf.title).assertIsDisplayed()
        compose.onNodeWithText(epub.title).assertDoesNotExist()
        openFilters()
        filter("בקריאה").performScrollTo().performClick().assertIsSelected()
        filter("PDF").assertIsSelected()
        closeFilters()
        compose.onNodeWithText("לא נמצאו ספרים").assertIsDisplayed()
        openFilters()
        filter("כל הפורמטים").performScrollTo().performClick()
        closeFilters()
        compose.onNodeWithText(epub.title).assertIsDisplayed()
        compose.onNodeWithText(pdf.title).assertDoesNotExist()
    }

    @Test fun compactLayoutRetainsHeadingAndCanExpandSearch() {
        library(compact = true)
        compose.onNodeWithText("ספרייה").assertIsDisplayed()
        compose.onNodeWithContentDescription("פתיחת חיפוש").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(pdf.title)
        compose.onNode(hasText(pdf.title) and !hasSetTextAction()).assertIsDisplayed()
        compose.onNodeWithText(epub.title).assertDoesNotExist()
        compose.onNodeWithContentDescription("ניקוי חיפוש").performClick()
        compose.onNodeWithText(epub.title).assertIsDisplayed()
    }

    @Test fun longPressOffersReadingStatusAndRemovalRequiresConfirmation() {
        var saved: Book? = null
        var removed: Book? = null
        library(onSave = { saved = it }, onRemove = { removed = it })
        compose.onNodeWithText(pdf.title).performTouchInput { longClick() }
        compose.onNodeWithText("פתיחת הספר").assertIsDisplayed()
        compose.onNodeWithText("פרטים, תגיות ומדפים").assertIsDisplayed()
        compose.onNode(hasText("הושלם") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(ReadingStatus.FINISHED, saved?.status)
            assertNotNull(saved?.finishedAt)
            assertEquals(pdf.id, saved?.id)
        }
        compose.onNodeWithContentDescription("אפשרויות ${pdf.title}").performClick()
        compose.onNodeWithText("הסרה מהספרייה").performScrollTo().performClick()
        compose.onNodeWithText("להסיר את הספר מהספרייה?").assertIsDisplayed()
        compose.runOnIdle { assertNull(removed) }
        compose.onNodeWithText("ביטול").performClick()
        compose.runOnIdle { assertNull(removed) }
        compose.onNodeWithContentDescription("אפשרויות ${pdf.title}").performClick()
        compose.onNodeWithText("הסרה מהספרייה").performScrollTo().performClick()
        compose.onNodeWithText("הסרה מהספרייה").performClick()
        compose.runOnIdle { assertEquals(pdf.id, removed?.id) }
    }

    @Test fun foldersNavigateActualSourcesOpenBooksAndPreserveFilteringAndContextActions() {
        var opened: Book? = null
        library(snapshot = Snapshot(books = listOf(pdf, epub), sources = listOf(
            FileSource(bookId = pdf.id, uri = "file:///storage/emulated/0/Books/Hebrew/first.pdf"),
            FileSource(bookId = epub.id, uri = "content://com.android.externalstorage.documents/document/primary%3ABooks%2FEnglish%2Fsecond.epub"))), onOpen = { opened = it })
        chooseView("תיקיות")
        compose.onNodeWithText("אחסון פנימי").performClick()
        compose.onNodeWithText("Books").performClick()
        compose.onNodeWithText("Hebrew").assertIsDisplayed()
        compose.onNodeWithText("English").assertIsDisplayed()
        openFilters()
        filter("PDF").performScrollTo().performClick()
        closeFilters()
        compose.onNodeWithText("English").assertDoesNotExist()
        compose.onNodeWithText("Hebrew").performClick()
        compose.onNodeWithText(pdf.title).performTouchInput { longClick() }
        compose.onNodeWithText("פתיחת הספר").assertIsDisplayed()
        compose.onNodeWithContentDescription("סגירת אפשרויות הספר").performClick()
        compose.onNodeWithText(pdf.title).performClick()
        compose.runOnIdle { assertEquals(pdf.id, opened?.id) }
        compose.onNodeWithContentDescription("תיקיית האב").performClick()
        compose.onNodeWithText("Hebrew").assertIsDisplayed()
        openFilters()
        filter("כל הפורמטים").performScrollTo().performClick()
        closeFilters()
        compose.onNodeWithText("English").assertIsDisplayed()
        chooseView("רשימה")
        compose.onNodeWithText(pdf.title).assertIsDisplayed()
        compose.onNodeWithText(epub.title).assertIsDisplayed()
    }

    @Test fun sortDialogShowsTheCurrentChoiceAndReordersTheList() {
        library(snapshot = Snapshot(books = listOf(epub, pdf)))
        chooseView("רשימה")
        compose.onNodeWithContentDescription("מיון: עדכון אחרון").performClick()
        compose.onNodeWithContentDescription("עדכון אחרון").assertIsSelected()
        compose.onNodeWithContentDescription("שם הספר").performClick()
        compose.onNodeWithContentDescription("מיון: שם הספר").assertIsDisplayed()
        val first = compose.onNodeWithText(pdf.title).fetchSemanticsNode().boundsInRoot.top
        val second = compose.onNodeWithText(epub.title).fetchSemanticsNode().boundsInRoot.top
        assertTrue("Sorting by title must reorder the books, not only change the label", first < second)
        compose.onNodeWithContentDescription("מיון: שם הספר").performClick()
        compose.onNodeWithContentDescription("שם הספר").assertIsSelected()
        compose.onNodeWithContentDescription("סגירת מיון הספרייה").performClick()
    }
}
