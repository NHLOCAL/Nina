package org.nina.app.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.MainActivity
import kotlinx.coroutines.runBlocking
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.Snapshot

@RunWith(AndroidJUnit4::class)
class SettingsHierarchyTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun settingsInputEntryOpensRealControlsAndCanReturnToSettings() {
        compose.onNodeWithText("הגדרות").performClick()
        compose.onNodeWithText("כפתורי דפדוף ו-E Ink").performScrollTo().performClick()
        compose.onNodeWithText("רוחב אזורי ההקשה").assertIsDisplayed()
        compose.onNodeWithText("מיפוי כפתורים").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("חזרה להגדרות").performClick()
        compose.onNodeWithText("מראה הקריאה").assertIsDisplayed()
    }

    @Test fun measurementHasItsOwnSettingsDestination() {
        compose.onNodeWithText("הגדרות").performClick()
        compose.onNodeWithText("מדידת קריאה").performScrollTo().performClick()
        compose.onNodeWithText("עצירת מדידה ללא פעילות", substring = true).assertIsDisplayed()
        compose.onNodeWithText("ביטול").performClick()
        compose.onNodeWithText("מראה הקריאה").assertIsDisplayed()
    }

    @Test fun libraryQueryAndViewSurviveSettingsAndDetailsRoundTrips() {
        val repository = compose.activity.repository
        val original = runBlocking { repository.snapshot() }
        val book = Book(id = "71f114a2-a54a-4c80-884d-8e30f51d71cb", title = "שמירת הקשר בספרייה", format = BookFormat.PDF)
        try {
            runBlocking { repository.importSnapshot(Snapshot(books = listOf(book)), true) }
            compose.waitUntil(15_000) { compose.onAllNodesWithText("ספר אחד").fetchSemanticsNodes().isNotEmpty() }
            if (compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty()) compose.onNodeWithContentDescription("פתיחת חיפוש").performClick()
            compose.onNode(hasSetTextAction()).performTextInput(book.title)
            compose.onNodeWithContentDescription("תצוגה: כריכות").performClick()
            compose.onNodeWithContentDescription("תצוגת רשימה").performClick()
            compose.onNode(hasText("הגדרות") and hasClickAction()).performClick()
            compose.onNode(hasText("ספרייה") and hasClickAction()).performClick()
            compose.onNode(hasSetTextAction()).assertTextContains(book.title)
            compose.onNodeWithContentDescription("תצוגה: רשימה").assertIsDisplayed()
            compose.onNodeWithContentDescription("אפשרויות ${book.title}").performClick()
            compose.onNodeWithText("פרטים, תגיות ומדפים").performClick()
            compose.onNodeWithText("חזרה לספרייה").performClick()
            compose.onNode(hasSetTextAction()).assertTextContains(book.title)
            compose.onNodeWithContentDescription("תצוגה: רשימה").assertIsDisplayed()
        } finally { runBlocking { repository.importSnapshot(original, true) } }
    }

    @Test fun measurementOpenAndSavePreservesExactExistingTimeout() {
        val repository = compose.activity.repository
        val original = runBlocking { repository.snapshot().settings }
        val timeout = 777_777L
        try {
            runBlocking { repository.updateSettings(original.copy(inactivityTimeoutMillis = timeout)) }
            compose.waitUntil(10_000) { repository.settings.value.inactivityTimeoutMillis == timeout }
            compose.onNodeWithText("הגדרות").performClick()
            compose.onNodeWithText("מדידת קריאה").performScrollTo().performClick()
            compose.onNodeWithText("שמירה").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("שמירה").fetchSemanticsNodes().isEmpty() }
            assertEquals(timeout, runBlocking { repository.snapshot().settings.inactivityTimeoutMillis })
        } finally { runBlocking { repository.updateSettings(original) } }
    }
}
