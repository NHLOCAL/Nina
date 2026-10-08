package org.nina.app.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.MainActivity
import org.nina.core.*
import java.util.UUID
import android.os.SystemClock

@RunWith(AndroidJUnit4::class)
class LibraryCapacityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun thousandBooksRenderAndHebrewSearchRemainsUsable() {
        val repository = compose.activity.repository
        val original = runBlocking { repository.snapshot() }
        val books = (0 until 1000).map { index -> Book(
            id = UUID.nameUUIDFromBytes("capacity-$index".toByteArray()).toString(),
            title = "ספר בדיקה $index", author = "מחבר ${index % 20}", tags = listOf("תגית ${index % 10}"),
            format = BookFormat.entries[index % BookFormat.entries.size], updatedAt = index.toLong(),
        ) }
        try {
            val importStart = SystemClock.elapsedRealtime()
            runBlocking { repository.importSnapshot(Snapshot(books = books), true) }
            val importMillis = SystemClock.elapsedRealtime() - importStart
            val renderStart = SystemClock.elapsedRealtime()
            compose.waitUntil(15_000) { compose.onAllNodesWithText("1000 ספרים").fetchSemanticsNodes().isNotEmpty() }
            val renderMillis = SystemClock.elapsedRealtime() - renderStart
            compose.onNodeWithText("הוספה").assertIsDisplayed()
            val queryStart = SystemClock.elapsedRealtime()
            compose.onNode(hasSetTextAction()).performTextInput("ספר בדיקה 999")
            val bookNode = hasText("ספר בדיקה 999") and !hasSetTextAction()
            compose.waitUntil(10_000) { compose.onAllNodes(bookNode).fetchSemanticsNodes().isNotEmpty() && compose.onAllNodesWithText("ספר בדיקה 998").fetchSemanticsNodes().isEmpty() }
            compose.onNode(bookNode).assertIsDisplayed()
            compose.onNodeWithText("הוספה").assertIsDisplayed()
            android.util.Log.i("NinaCapacity", "books=1000 importMillis=$importMillis renderMillis=$renderMillis queryMillis=${SystemClock.elapsedRealtime() - queryStart}")
        } finally { runBlocking { repository.importSnapshot(original, true) } }
    }
}
