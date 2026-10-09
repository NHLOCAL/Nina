package org.nina.app.reader

import android.content.Intent
import android.graphics.RectF
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.withId
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.NinaApplication
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.FileSource

@RunWith(AndroidJUnit4::class)
class ReaderMenuTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val repository get() = (context.applicationContext as NinaApplication).repository

    private fun children(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(children(view.getChildAt(index)))
    }

    @Test fun pdfMenuKeepsPageVisibleValidatesJumpAndAppliesVisualCrop() {
        val file = File(context.cacheDir, "menu-test.pdf")
        instrumentation.context.assets.open("hebrew-blank-cover.pdf").use { input -> file.outputStream().use { input.copyTo(it) } }
        val book = Book(title = "בדיקת תפריט", format = BookFormat.PDF)
        runBlocking { repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString(), available = true)) }
        val scenario = ActivityScenario.launch<PdfReaderActivity>(Intent(context, PdfReaderActivity::class.java).putExtra("bookId", book.id))
        try {
            compose.waitUntil(15_000) {
                var ready = false
                scenario.onActivity { ready = children(it.window.decorView).filterIsInstance<PdfPageView>().any { view -> view.image != null } }
                ready
            }
            scenario.onActivity { activity -> val view = children(activity.window.decorView).filterIsInstance<PdfPageView>().first(); view.onTap?.invoke(view.width / 2f) }
            compose.waitUntil(5_000) { runCatching { compose.onNodeWithContentDescription("סגירה וחזרה לקריאה").assertIsDisplayed(); true }.getOrDefault(false) }
            compose.onNodeWithContentDescription("סגירה וחזרה לקריאה").assertIsDisplayed()
            compose.onNodeWithText("חזרה לספרייה").assertIsDisplayed()
            onView(withId(com.google.android.material.R.id.design_bottom_sheet)).check { view, error ->
                if (error != null) throw error
                val location = IntArray(2)
                view.getLocationOnScreen(location)
                assertTrue("Sheet must leave the upper half of the document visible", view.height <= context.resources.displayMetrics.heightPixels / 2f + 2)
                assertTrue("Sheet belongs in the lower half, allowing system bar insets", location[1] >= context.resources.displayMetrics.heightPixels * 0.45f)
            }
            compose.onNode(hasSetTextAction()).performTextReplacement("9999")
            compose.onNodeWithText("מעבר").assertIsNotEnabled()
            compose.onNode(hasSetTextAction()).performTextReplacement("2")
            compose.onNodeWithText("מעבר").assertIsEnabled().performClick()
            compose.waitUntil(10_000) {
                var ready = false
                scenario.onActivity { ready = children(it.window.decorView).filterIsInstance<PdfPageView>().any { view -> view.image?.text?.contains("שלום") == true } }
                ready
            }
            scenario.onActivity { activity -> val view = children(activity.window.decorView).filterIsInstance<PdfPageView>().first(); view.onTap?.invoke(view.width / 2f) }
            compose.onNodeWithText("תצוגה").performClick()
            compose.onNodeWithText("חזרה לספרייה").assertIsDisplayed()
            compose.onNodeWithText("חיתוך שוליים").performClick()
            compose.onNodeWithText("5%").performScrollTo().performClick()
            compose.onNodeWithText("החלת החיתוך").assertIsDisplayed().performClick()
            scenario.onActivity { activity ->
                val view = children(activity.window.decorView).filterIsInstance<PdfPageView>().first()
                assertEquals(RectF(0.05f, 0.05f, 0.95f, 0.95f), view.crop)
            }
            scenario.onActivity { activity -> val view = children(activity.window.decorView).filterIsInstance<PdfPageView>().first(); view.onTap?.invoke(view.width / 2f) }
            compose.onNodeWithText("תצוגה").performClick()
            compose.onNodeWithText("חיתוך שוליים").performClick()
            compose.onNodeWithText("איפוס").performScrollTo().performClick()
            compose.onNodeWithContentDescription("סגירה וחזרה לקריאה").performClick()
            scenario.onActivity { activity ->
                val view = children(activity.window.decorView).filterIsInstance<PdfPageView>().first()
                assertEquals("Dismissed crop changes must not alter the document", RectF(0.05f, 0.05f, 0.95f, 0.95f), view.crop)
            }
        } finally {
            scenario.close()
            runBlocking { repository.removeBook(book.id) }
            file.delete()
        }
    }
}
