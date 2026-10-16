@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package org.nina.app.reader

import android.content.Intent
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.test.filters.SdkSuppress
import java.util.concurrent.CopyOnWriteArrayList
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.withId
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.NinaApplication
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.FileSource
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positions

@RunWith(AndroidJUnit4::class)
class ReaderMenuTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val repository get() = (context.applicationContext as NinaApplication).repository

    @Test @SdkSuppress(minSdkVersion = 29)
    fun firstVisibleMenuFrameIsAlreadyAnchoredAtTheBottom() {
        withPdf(fixture("hebrew-text.pdf"), deleteFile = true) { _, scenario ->
            repeat(3) { opening ->
                val frames = CopyOnWriteArrayList<Pair<Int, Int>>()
                scenario.onActivity { activity ->
                    PdfReaderActivity::class.java.getDeclaredMethod("showReaderMenu").apply { isAccessible = true }.invoke(activity)
                    val root = WindowInspector.getGlobalWindowViews().last {
                        it.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) != null }
                    val sheet = root.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                    sheet.viewTreeObserver.addOnDrawListener {
                        if (sheet.alpha > 0f && sheet.isShown) {
                            val origin = IntArray(2)
                            val visible = android.graphics.Rect()
                            sheet.getLocationOnScreen(origin)
                            root.getWindowVisibleDisplayFrame(visible)
                            frames.add(origin[1] + sheet.height to visible.bottom)
                        }
                    }
                }
                compose.waitUntil(10_000) { frames.isNotEmpty() }
                assertTrue("Opening $opening must never paint a menu at the top before anchoring", frames.all { kotlin.math.abs(it.first - it.second) <= 1 })
                android.util.Log.i("NinaMenuFrame", "opening=$opening visibleFrames=${frames.size} firstBottom=${frames.first().first} displayBottom=${frames.first().second}")
                compose.onNodeWithContentDescription("סגירה וחזרה לקריאה").performClick()
            }
        }
    }

    private fun children(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(children(view.getChildAt(index)))
    }

    private fun fixture(name: String) = File(context.cacheDir, "menu-$name").also { file ->
        instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
    }

    private fun <A : TrackedReaderActivity> openMenu(scenario: ActivityScenario<A>) {
        scenario.onActivity { activity ->
            activity.javaClass.getDeclaredMethod("showReaderMenu").apply { isAccessible = true }.invoke(activity)
        }
        try {
            awaitStableSlider()
        } catch (failure: Throwable) {
            compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().indices.forEach { index ->
                compose.onAllNodes(isRoot(), useUnmergedTree = true)[index].printToLog("NinaMenuDiagnostic")
            }
            throw failure
        }
    }

    /** Compose can be idle while the native bottom sheet is still animating into place. */
    private fun awaitStableSlider() {
        var previousBounds: RectF? = null
        var stableSince = 0L
        compose.waitUntil(5_000) {
            runCatching {
                compose.onNodeWithContentDescription("סגירה וחזרה לקריאה").assertIsDisplayed()
                val slider = compose.onNodeWithContentDescription("מיקום בספר").assertIsDisplayed().fetchSemanticsNode()
                var screenBounds: RectF? = null
                onView(withId(com.google.android.material.R.id.design_bottom_sheet)).check { view, error ->
                    if (error != null) throw error
                    val owner = children(view).filterIsInstance<ComposeView>().single()
                    val origin = IntArray(2)
                    owner.getLocationOnScreen(origin)
                    val visible = android.graphics.Rect()
                    // A floating bottom window has a nonzero screen origin. Compare
                    // the slider and its clipping rectangle in the same coordinate space.
                    check(owner.getLocalVisibleRect(visible))
                    visible.offset(origin[0], origin[1])
                    val bounds = slider.boundsInRoot
                    val actual = RectF(bounds.left + origin[0], bounds.top + origin[1], bounds.right + origin[0], bounds.bottom + origin[1])
                    check(actual.width() > 0f && actual.height() > 0f && RectF(visible).contains(actual))
                    screenBounds = actual
                }
                val now = SystemClock.uptimeMillis()
                if (screenBounds != previousBounds) {
                    previousBounds = screenBounds
                    stableSince = now
                }
                now - stableSince >= 150
            }.getOrElse {
                previousBounds = null
                stableSince = 0L
                false
            }
        }
    }

    private fun assertDirectControls(locationField: String, hasContents: Boolean = false) {
        compose.onNodeWithContentDescription(locationField).assertDoesNotExist()
        compose.onNodeWithContentDescription("מעבר למיקום שנבחר").assertDoesNotExist()
        compose.onNodeWithContentDescription("בחירת מיקום מדויק").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("מיקום בספר").assertIsDisplayed()
        compose.onNodeWithContentDescription("חזרה למסך הקודם").assertIsDisplayed()
        // Book-level actions live in the fixed top bar; destinations stay in the panel.
        listOf("חיפוש בספר", "הוספת סימנייה").forEach { description ->
            compose.onNodeWithContentDescription(description).assertIsDisplayed()
        }
        compose.onNodeWithContentDescription("הערות וסימניות").performScrollTo().assertIsDisplayed()
        if (hasContents) compose.onNodeWithContentDescription("תוכן עניינים").performScrollTo().assertIsDisplayed()
        else compose.onNodeWithContentDescription("תוכן עניינים").assertDoesNotExist()
        listOf("ניווט", "תצוגה", "עוד").forEach { title ->
            compose.onNode(hasText(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertDoesNotExist()
        }
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertCountEquals(0)
    }

    private fun openExactJump() {
        compose.onNodeWithContentDescription("בחירת מיקום מדויק").performScrollTo().performClick()
        compose.onNodeWithContentDescription("מעבר למיקום שנבחר").assertIsDisplayed()
    }

    /** Reach the actual edge: 98% can still be position two in a long book. */
    private fun slideToStart() {
        awaitStableSlider()
        compose.onNodeWithContentDescription("מיקום בספר").performTouchInput {
            swipe(Offset(width * .15f, center.y), Offset(right, center.y), durationMillis = 350)
        }
        compose.waitUntil(5_000) {
            val range = compose.onNodeWithContentDescription("מיקום בספר").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
            range.current == range.range.start
        }
    }

    private fun withPdf(file: File, deleteFile: Boolean = false, check: (Book, ActivityScenario<PdfReaderActivity>) -> Unit) {
        val book = Book(title = "בדיקת תפריט PDF", format = BookFormat.PDF)
        runBlocking { repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString(), available = true)) }
        val scenario = ActivityScenario.launch<PdfReaderActivity>(Intent(context, PdfReaderActivity::class.java).putExtra("bookId", book.id))
        try {
            compose.waitUntil(20_000) {
                var ready = false
                scenario.onActivity { ready = children(it.window.decorView).filterIsInstance<PdfPageView>().any { view -> view.image != null } }
                ready
            }
            check(book, scenario)
        } finally {
            scenario.close()
            runBlocking { repository.removeBook(book.id) }
            if (deleteFile) file.delete()
        }
    }

    private fun awaitPdfPage(book: Book, expectedPage: Int) {
        compose.waitUntil(15_000) {
            runBlocking { repository.position(book.id) }?.locator?.let { JSONObject(it).optInt("page", -1) == expectedPage } == true
        }
    }

    private fun withEpub(file: File, deleteFile: Boolean = false, check: (Book, ActivityScenario<EpubReaderActivity>) -> Unit) {
        val book = Book(title = "בדיקת תפריט EPUB", format = BookFormat.EPUB)
        runBlocking { repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString(), available = true)) }
        val scenario = ActivityScenario.launch<EpubReaderActivity>(Intent(context, EpubReaderActivity::class.java).putExtra("bookId", book.id))
        try {
            compose.waitUntil(30_000) {
                var ready = false
                scenario.onActivity { activity ->
                    val nav = activity.supportFragmentManager.findFragmentByTag("epub") as? EpubNavigatorFragment
                    ready = nav?.currentLocator?.value?.locations?.position != null && nav?.view?.isShown == true
                }
                ready
            }
            check(book, scenario)
        } finally {
            scenario.close()
            runBlocking { repository.removeBook(book.id) }
            if (deleteFile) file.delete()
        }
    }

    private fun epubProgress(scenario: ActivityScenario<EpubReaderActivity>): Double {
        var progress = 0.0
        scenario.onActivity { activity ->
            val locator = (activity.supportFragmentManager.findFragmentByTag("epub") as EpubNavigatorFragment).currentLocator.value
            progress = locator.locations.totalProgression ?: locator.locations.progression ?: 0.0
        }
        return progress
    }

    private fun epubPositionCount(scenario: ActivityScenario<EpubReaderActivity>): Int {
        val publication = AtomicReference<Publication>()
        scenario.onActivity { activity ->
            publication.set(EpubReaderActivity::class.java.getDeclaredField("publication").apply { isAccessible = true }.get(activity) as Publication)
        }
        return runBlocking { publication.get().positions().size }
    }

    private fun checkEpubNavigation(book: Book, scenario: ActivityScenario<EpubReaderActivity>) {
        val initial = epubProgress(scenario)
        openMenu(scenario)
        assertDirectControls("מעבר למיקום", hasContents = true)
        compose.onNodeWithContentDescription("גופן").performScrollTo().assertIsDisplayed()
        openExactJump()
        compose.onNodeWithContentDescription("מעבר למיקום").performScrollTo().performTextReplacement("999999")
        compose.onNodeWithContentDescription("מעבר למיקום שנבחר").assertIsNotEnabled()
        compose.onNodeWithContentDescription("מעבר למיקום").performScrollTo().performTextReplacement("2")
        compose.onNodeWithContentDescription("מעבר למיקום שנבחר").assertIsEnabled().performClick()
        compose.waitUntil(20_000) {
            epubProgress(scenario) > initial + .00001 && (runBlocking { repository.position(book.id) }?.progression ?: 0.0) > initial + .00001
        }
        val advanced = epubProgress(scenario)
        openMenu(scenario)
        slideToStart()
        compose.waitUntil(20_000) {
            epubProgress(scenario) < advanced - .00001 && (runBlocking { repository.position(book.id) }?.progression ?: 1.0) < advanced - .00001
        }
        compose.onNodeWithContentDescription("סגירה וחזרה לקריאה").performClick()
    }

    private fun externalFile(argument: String, extension: String): File {
        val requested = InstrumentationRegistry.getArguments().getString(argument)
        val file = requested?.let(::File) ?: File(context.getExternalFilesDir(null), "nina-real.$extension")
        assumeTrue("External $extension fixture is optional; provide $argument", file.isFile && file.canRead())
        return file
    }

    @Test fun pdfMenuKeepsPageVisibleValidatesJumpAndOpensFullPageCrop() {
        withPdf(fixture("hebrew-blank-cover.pdf"), deleteFile = true) { book, scenario ->
            openMenu(scenario)
            assertDirectControls("מעבר לעמוד")
            compose.onNodeWithContentDescription("התאמה לעמוד").performScrollTo().assertIsSelected()
            compose.onNodeWithContentDescription("התאמה לרוחב").performScrollTo().assertIsNotSelected().performClick()
            compose.onNodeWithContentDescription("התאמה לרוחב").assertIsSelected()
            compose.onNodeWithContentDescription("התאמה לעמוד").performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithContentDescription("אפשרויות תצוגה").performScrollTo().assertIsDisplayed()
            run {
                val density = context.resources.displayMetrics.density
                val sheet = compose.onNodeWithTag("reader-sheet").fetchSemanticsNode().boundsInRoot
                val bar = compose.onNodeWithTag("reader-top-bar").fetchSemanticsNode().boundsInRoot
                val configuration = context.resources.configuration
                val maximumFraction = if (configuration.screenHeightDp < 500 || configuration.fontScale >= 1.5f) .88f else .78f
                assertTrue("Adaptive sheet must retain visible reading context", sheet.height <= context.resources.displayMetrics.heightPixels * maximumFraction + 2)
                assertTrue("The page must stay visible between the top bar and the panel", sheet.top - bar.bottom >= 120 * density)
                if (configuration.screenWidthDp >= 600 && configuration.fontScale <= 1.1f) {
                    assertTrue("The normal tablet menu must size to its compact content", sheet.height <= 340 * density)
                }
            }
            openExactJump()
            compose.onNodeWithContentDescription("מעבר לעמוד").performScrollTo().performTextReplacement("9999")
            compose.onNodeWithContentDescription("מעבר למיקום שנבחר").assertIsNotEnabled()
            compose.onNodeWithContentDescription("מעבר לעמוד").performScrollTo().performTextReplacement("2")
            compose.onNodeWithContentDescription("מעבר למיקום שנבחר").assertIsEnabled().performClick()
            awaitPdfPage(book, 1)
            openMenu(scenario)
            slideToStart()
            awaitPdfPage(book, 0)
            compose.onNodeWithContentDescription("אפשרויות תצוגה").performScrollTo().performClick()
            compose.onNodeWithText("חיתוך שוליים").performScrollTo().performClick()
            compose.onNodeWithContentDescription("סגירה וחזרה לקריאה").assertDoesNotExist()
            scenario.onActivity { activity ->
                val view = children(activity.window.decorView).filterIsInstance<PdfPageView>().first()
                assertTrue("Crop must edit the actual reading page", view.isCropEditing)
                assertNotNull(view.cropPageBounds())
                assertEquals(RectF(0f, 0f, 1f, 1f), view.crop)
            }
            compose.onNodeWithText("החלת החיתוך").assertIsDisplayed().performClick()
            scenario.onActivity { activity ->
                val view = children(activity.window.decorView).filterIsInstance<PdfPageView>().first()
                assertFalse(view.isCropEditing)
                assertEquals(RectF(0f, 0f, 1f, 1f), view.crop)
            }
        }
    }

    @Test fun readerPanelShowsBookContextAndSavedMarksWithoutDisabledContents() {
        withPdf(fixture("hebrew-blank-cover.pdf"), deleteFile = true) { book, scenario ->
            openMenu(scenario)
            compose.onNodeWithText(book.title).assertIsDisplayed()
            compose.onNodeWithContentDescription("חזרה למסך הקודם").assertIsDisplayed()
            compose.onNodeWithContentDescription("תוכן עניינים").assertDoesNotExist()
            compose.onNodeWithContentDescription("הוספת סימנייה").performClick()
            compose.waitUntil(5_000) {
                runBlocking { repository.snapshot() }.annotations.any { it.bookId == book.id && !it.deleted }
            }
            // The same top-bar action now reflects and removes the bookmark on this page.
            compose.waitUntil(5_000) { runCatching { compose.onNodeWithContentDescription("הסרת הסימנייה").assertExists() }.isSuccess }
            compose.onNodeWithContentDescription("הסרת הסימנייה").performClick()
            compose.waitUntil(5_000) {
                runBlocking { repository.snapshot() }.annotations.none { it.bookId == book.id && !it.deleted }
            }
            compose.waitUntil(5_000) { runCatching { compose.onNodeWithContentDescription("הוספת סימנייה").assertExists() }.isSuccess }
            compose.onNodeWithContentDescription("הוספת סימנייה").performClick()
            compose.waitUntil(5_000) {
                runBlocking { repository.snapshot() }.annotations.any { it.bookId == book.id && !it.deleted }
            }
            compose.onNodeWithContentDescription("סגירה וחזרה לקריאה").performClick()
            openMenu(scenario)
            openExactJump()
            compose.onNodeWithContentDescription("מעבר לעמוד").performScrollTo().performTextReplacement("2")
            compose.onNodeWithContentDescription("מעבר למיקום שנבחר").performClick()
            awaitPdfPage(book, 1)
            openMenu(scenario)
            compose.onNodeWithText("הערות וסימניות").performScrollTo().performClick()
            compose.onNodeWithText("סימנייה").assertIsDisplayed().performClick()
            awaitPdfPage(book, 0)
            openMenu(scenario)
            compose.onNodeWithText("הערות וסימניות").performScrollTo().performClick()
            compose.onNodeWithContentDescription("חזרה בתפריט").performClick()
            compose.onNodeWithText(book.title).assertIsDisplayed()
            compose.onNodeWithContentDescription("סגירה וחזרה לקריאה").performClick()
        }
    }

    @Test fun pdfContrastReturnsToParentAndCropBackReturnsToReader() {
        withPdf(fixture("hebrew-blank-cover.pdf"), deleteFile = true) { book, scenario ->
            openMenu(scenario)
            compose.onNodeWithContentDescription("אפשרויות תצוגה").performScrollTo().performClick()
            compose.onNodeWithText("תצוגת PDF").assertIsDisplayed()
            compose.onNodeWithText("ניגודיות").performScrollTo().performClick()
            compose.onNodeWithText("ביטול").performClick()
            compose.onNodeWithText("תצוגת PDF").assertIsDisplayed()
            compose.onNodeWithText("ניגודיות").performScrollTo().performClick()
            compose.onNodeWithText("החלה").performClick()
            compose.onNodeWithText("תצוגת PDF").assertIsDisplayed()
            compose.onNodeWithText("ניגודיות").performScrollTo().performClick()
            androidx.test.espresso.Espresso.pressBack()
            compose.onNodeWithText("תצוגת PDF").assertIsDisplayed()
            compose.onNodeWithText("חיתוך שוליים").performScrollTo().performClick()
            androidx.test.espresso.Espresso.pressBack()
            scenario.onActivity { activity ->
                val view = children(activity.window.decorView).filterIsInstance<PdfPageView>().first()
                assertFalse("Back exits the full-page editor", view.isCropEditing)
                assertEquals("Back cancels staged crop", RectF(0f, 0f, 1f, 1f), view.crop)
            }
            openMenu(scenario)
            compose.onNodeWithText(book.title).assertIsDisplayed()
            compose.onNodeWithContentDescription("סגירה וחזרה לקריאה").performClick()
        }
    }

    @Test fun epubMenuExposesDirectControlsAndPersistsExactAndSliderNavigation() {
        withEpub(fixture("hebrew.epub"), deleteFile = true) { book, scenario ->
            assertTrue("EPUB fixture must support an exact jump", epubPositionCount(scenario) >= 2)
            checkEpubNavigation(book, scenario)
        }
    }

    @Test fun externalEpubUsesTheSameDirectNavigationWithoutReadingContentIntoLogs() {
        withEpub(externalFile("real_epub_path", "epub")) { book, scenario ->
            assumeTrue("External EPUB needs at least two positions", epubPositionCount(scenario) >= 2)
            checkEpubNavigation(book, scenario)
        }
    }

    @Test fun externalPdfUsesTheSameDirectNavigationWithoutReadingContentIntoLogs() {
        withPdf(externalFile("real_pdf_path", "pdf")) { book, scenario ->
            var pages = 0
            scenario.onActivity { activity ->
                pages = (PdfReaderActivity::class.java.getDeclaredField("engine").apply { isAccessible = true }.get(activity) as PdfiumEngine).pageCount
            }
            assumeTrue("External PDF needs at least two pages", pages >= 2)
            openMenu(scenario)
            assertDirectControls("מעבר לעמוד")
            openExactJump()
            compose.onNodeWithContentDescription("מעבר לעמוד").performScrollTo().performTextReplacement("2")
            compose.onNodeWithContentDescription("מעבר למיקום שנבחר").performClick()
            awaitPdfPage(book, 1)
            openMenu(scenario)
            slideToStart()
            awaitPdfPage(book, 0)
            compose.onNodeWithContentDescription("סגירה וחזרה לקריאה").performClick()
        }
    }
}
