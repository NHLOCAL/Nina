package org.nina.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.Snapshot

@RunWith(AndroidJUnit4::class)
class LibraryLoadingTest {
    @get:Rule val compose = createComposeRule()

    private val state = mutableStateOf(false to Snapshot())

    private fun library(loaded: Boolean, snapshot: Snapshot) {
        state.value = loaded to snapshot
        compose.setContent {
            NinaTheme {
                Column(Modifier.width(360.dp).fillMaxSize()) {
                    LibraryScreen(state.value.second, onOpen = {}, onDetails = {}, onAdd = {}, search = { emptySet() }, onSave = {}, onRemove = {}, loaded = state.value.first)
                }
            }
        }
    }

    @Test fun coldStartWithBooksNeverShowsEmptyState() {
        library(loaded = false, snapshot = Snapshot())
        compose.onNodeWithTag("library-loading").assertExists()
        compose.onNodeWithText("אין ספרים בספרייה").assertDoesNotExist()
        compose.onNodeWithText("הוספת הספר הראשון").assertDoesNotExist()

        compose.runOnIdle { state.value = true to Snapshot(books = listOf(Book(id = "3b0e5c0a-2f8e-4d55-9a4e-6f1c2d7b8a90", title = "ספר בדיקה", format = BookFormat.PDF))) }
        compose.onNodeWithTag("library-loading").assertDoesNotExist()
        compose.onNodeWithText("אין ספרים בספרייה").assertDoesNotExist()
        compose.onAllNodesWithText("ספר בדיקה").onFirst().assertExists()
    }

    @Test fun loadedEmptyLibraryShowsEmptyState() {
        library(loaded = true, snapshot = Snapshot())
        compose.onNodeWithTag("library-loading").assertDoesNotExist()
        compose.onNodeWithText("אין ספרים בספרייה").assertIsDisplayed()
        compose.onNodeWithText("הוספת הספר הראשון").assertIsDisplayed()
    }
}
