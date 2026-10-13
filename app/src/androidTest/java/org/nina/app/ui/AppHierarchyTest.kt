package org.nina.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.ReadingStatus
import org.nina.core.Snapshot
import org.nina.core.FileSource
import org.nina.core.ReadingPosition

@RunWith(AndroidJUnit4::class)
class AppHierarchyTest {
    @get:Rule val compose = createComposeRule()
    private val readingPdf = Book(id = "71f114a2-a54a-4c80-884d-8e30f51d71cb", title = "PDF בקריאה", format = BookFormat.PDF, status = ReadingStatus.READING)
    private val unreadPdf = Book(id = "a27f2b05-e753-4204-8e17-ae1a9db6d395", title = "PDF חדש", format = BookFormat.PDF)
    private val readingEpub = Book(id = "fd732af4-84ed-4e15-aa16-87e802248e89", title = "EPUB בקריאה", format = BookFormat.EPUB, status = ReadingStatus.READING)

    private fun library(fontScale: Float = 1f, compactHeight: Boolean = false, onOpen: (Book) -> Unit = {}) {
        compose.setContent {
            NinaTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale), LocalCompactHeight provides compactHeight) {
                    // 216dp leaves room for 104dp navigation and system insets on a 360dp-high display.
                    Column(if (compactHeight) Modifier.size(width = 640.dp, height = 216.dp) else Modifier.width(360.dp).fillMaxSize()) {
                        LibraryScreen(Snapshot(books = listOf(readingPdf, unreadPdf, readingEpub)),
                            onOpen = onOpen, onDetails = {}, onAdd = {}, search = { emptySet() }, onSave = {}, onRemove = {})
                    }
                }
            }
        }
    }

    @Test fun libraryToolsNameTheirPurposeAndCurrentSelection() {
        library()
        compose.onNodeWithContentDescription("סינון: הכול").assertIsDisplayed().assertHeightIsEqualTo(48.dp)
        compose.onNodeWithContentDescription("מיון: עדכון אחרון").assertIsDisplayed().assertHeightIsEqualTo(48.dp)
        compose.onNodeWithContentDescription("תצוגה: כריכות").assertIsDisplayed().assertHeightIsEqualTo(48.dp).performClick()
        compose.onNodeWithContentDescription("תצוגת רשימה").performClick()
        compose.onNodeWithContentDescription("תצוגה: רשימה").assertIsDisplayed()
    }

    @Test fun largeTextKeepsNamedLibraryActionsAndTouchTargets() {
        library(fontScale = 2f)
        compose.onNodeWithText("הוספה").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("סינון: הכול").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("מיון: עדכון אחרון").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("תצוגה: כריכות").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test fun statusAndFormatFiltersCombineWithoutClearingEachOther() {
        library()
        compose.onNodeWithContentDescription("תצוגה: כריכות").performClick()
        compose.onNodeWithContentDescription("תצוגת רשימה").performClick()
        compose.onNodeWithContentDescription("סינון: הכול").performClick()
        compose.onNodeWithText("מצב קריאה").assertIsDisplayed()
        compose.onNodeWithText("פורמט").performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("בקריאה") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performScrollTo().performClick()
        compose.onNode(hasText("PDF") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performScrollTo().performClick()
        compose.onNodeWithText("סיום").performClick()
        compose.onNodeWithText(readingPdf.title).assertIsDisplayed()
        compose.onNodeWithText(unreadPdf.title).assertDoesNotExist()
        compose.onNodeWithText(readingEpub.title).assertDoesNotExist()
        compose.onNodeWithText("ניקוי סינון").performClick()
        compose.onNodeWithText(unreadPdf.title).assertExists()
        compose.onNodeWithText(readingEpub.title).assertExists()
    }

    @Test fun mobileCoverGridUsesTwoColumnsInHebrewReadingOrder() {
        library()
        val first = compose.onNodeWithText(readingPdf.title).fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithText(unreadPdf.title).fetchSemanticsNode().boundsInRoot
        assertTrue("The first two books must share one row at 360dp", kotlin.math.abs(first.top - second.top) < 1f)
        assertTrue("Hebrew library order must start on the right", first.left > second.left)
    }

    @Test fun landscapeWithLargeTextKeepsBooksAndAllCollectionToolsReachable() {
        var opened: Book? = null
        library(fontScale = 2f, compactHeight = true, onOpen = { opened = it })
        compose.onNodeWithText(readingPdf.title).assertIsDisplayed()
        compose.onNodeWithContentDescription("כלי הספרייה").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithContentDescription("סינון: הכול").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("תצוגה: רשימה").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("מיון: עדכון אחרון").performScrollTo().performClick()
        compose.onNodeWithContentDescription("שם הספר").performClick()
        compose.onNodeWithText(readingEpub.title).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(readingEpub.id, opened?.id) }
    }

    @Test fun resumeOpensLatestAvailableUnfinishedBookAndDisappearsDuringSearch() {
        var opened: Book? = null
        val finished = unreadPdf.copy(status = ReadingStatus.FINISHED)
        val snapshot = Snapshot(books = listOf(readingPdf, finished, readingEpub),
            sources = listOf(FileSource(bookId = readingPdf.id), FileSource(bookId = finished.id)),
            positions = listOf(ReadingPosition(bookId = readingPdf.id, progression = .4, updatedAt = 1),
                ReadingPosition(bookId = finished.id, progression = 1.0, updatedAt = 2),
                ReadingPosition(bookId = readingEpub.id, progression = .2, updatedAt = 3)))
        compose.setContent {
            NinaTheme {
                Column(Modifier.width(600.dp).fillMaxSize()) {
                    LibraryScreen(snapshot, onOpen = { opened = it }, onDetails = {}, onAdd = {}, search = { emptySet() }, onSave = {}, onRemove = {})
                }
            }
        }
        compose.onNodeWithContentDescription("המשך קריאה: ${readingPdf.title}").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(readingPdf.id, opened?.id) }
        compose.onNodeWithContentDescription("פתיחת חיפוש").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(readingPdf.title)
        compose.onNodeWithContentDescription("המשך קריאה: ${readingPdf.title}").assertDoesNotExist()
        compose.onNodeWithContentDescription("ניקוי חיפוש").performClick()
        compose.onNodeWithContentDescription("המשך קריאה: ${readingPdf.title}").assertIsDisplayed()
    }
}
