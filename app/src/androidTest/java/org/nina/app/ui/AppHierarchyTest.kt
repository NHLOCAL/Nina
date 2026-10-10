package org.nina.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.ReadingStatus
import org.nina.core.Snapshot

@RunWith(AndroidJUnit4::class)
class AppHierarchyTest {
    @get:Rule val compose = createComposeRule()
    private val readingPdf = Book(id = "71f114a2-a54a-4c80-884d-8e30f51d71cb", title = "PDF בקריאה", format = BookFormat.PDF, status = ReadingStatus.READING)
    private val unreadPdf = Book(id = "a27f2b05-e753-4204-8e17-ae1a9db6d395", title = "PDF חדש", format = BookFormat.PDF)
    private val readingEpub = Book(id = "fd732af4-84ed-4e15-aa16-87e802248e89", title = "EPUB בקריאה", format = BookFormat.EPUB, status = ReadingStatus.READING)

    private fun library(fontScale: Float = 1f) {
        compose.setContent {
            NinaTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Column(Modifier.width(360.dp).fillMaxSize()) {
                        LibraryScreen(Snapshot(books = listOf(readingPdf, unreadPdf, readingEpub)),
                            onOpen = {}, onDetails = {}, onAdd = {}, search = { emptySet() }, onSave = {}, onRemove = {})
                    }
                }
            }
        }
    }

    @Test fun libraryToolsNameTheirPurposeAndCurrentSelection() {
        library()
        compose.onNodeWithText("סינון: הכול").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("מיון: עדכון אחרון").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("תצוגה: כריכות").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("תצוגת רשימה").performClick()
        compose.onNodeWithText("תצוגה: רשימה").assertIsDisplayed()
    }

    @Test fun largeTextKeepsNamedLibraryActionsAndTouchTargets() {
        library(fontScale = 2f)
        compose.onNodeWithText("הוספה").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("סינון: הכול").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("מיון: עדכון אחרון").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("תצוגה: כריכות").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test fun statusAndFormatFiltersCombineWithoutClearingEachOther() {
        library()
        compose.onNodeWithText("תצוגה: כריכות").performClick()
        compose.onNodeWithContentDescription("תצוגת רשימה").performClick()
        compose.onNodeWithText("סינון: הכול").performClick()
        compose.onNodeWithText("מצב קריאה").assertIsDisplayed()
        compose.onNodeWithText("פורמט").assertIsDisplayed()
        compose.onNode(hasText("בקריאה") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performClick()
        compose.onNode(hasText("PDF") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performScrollTo().performClick()
        compose.onNodeWithText("סיום").performClick()
        compose.onNodeWithText(readingPdf.title).assertIsDisplayed()
        compose.onNodeWithText(unreadPdf.title).assertDoesNotExist()
        compose.onNodeWithText(readingEpub.title).assertDoesNotExist()
        compose.onNodeWithText("ניקוי סינון").performClick()
        compose.onNodeWithText(unreadPdf.title).assertExists()
        compose.onNodeWithText(readingEpub.title).assertExists()
    }
}
