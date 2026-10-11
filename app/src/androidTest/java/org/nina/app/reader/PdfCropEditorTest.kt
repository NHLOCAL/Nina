package org.nina.app.reader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.GeneralClickAction
import androidx.test.espresso.action.GeneralSwipeAction
import androidx.test.espresso.action.Press
import androidx.test.espresso.action.Swipe
import androidx.test.espresso.action.Tap
import androidx.test.espresso.action.ViewActions.pressKey
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.NinaApplication
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.FileSource

/** Exercise the actual page, native input, staged edits and saved reading state. */
@RunWith(AndroidJUnit4::class)
class PdfCropEditorTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val repository get() = (context.applicationContext as NinaApplication).repository
    private val pageMatcher = isAssignableFrom(PdfPageView::class.java)
    private var lastCropGesture = "No crop gesture"

    private data class ReadingState(val crop: RectF, val zoom: Float, val panX: Float, val panY: Float,
        val rotation: Int, val page: Int, val automatic: Boolean)

    private fun children(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(children(view.getChildAt(index)))
    }

    private fun pageView(activity: PdfReaderActivity) = children(activity.window.decorView).filterIsInstance<PdfPageView>().single()

    private fun nativeState(scenario: ActivityScenario<PdfReaderActivity>): ReadingState {
        lateinit var result: ReadingState
        scenario.onActivity { activity ->
            val view = pageView(activity)
            result = ReadingState(RectF(view.crop), view.zoom, view.panX, view.panY, view.rotation,
                PdfReaderActivity::class.java.getDeclaredField("page").apply { isAccessible = true }.getInt(activity),
                PdfReaderActivity::class.java.getDeclaredField("autoCrop").apply { isAccessible = true }.getBoolean(activity))
        }
        return result
    }

    private fun savedState(book: Book): ReadingState? = runBlocking { repository.position(book.id) }?.locator?.let { locator ->
        val state = JSONObject(locator)
        val crop = state.getJSONArray("crop")
        ReadingState(RectF(crop.getDouble(0).toFloat(), crop.getDouble(1).toFloat(),
            crop.getDouble(2).toFloat(), crop.getDouble(3).toFloat()), state.getDouble("zoom").toFloat(),
            state.getDouble("x").toFloat(), state.getDouble("y").toFloat(), state.getInt("rotation"),
            state.getInt("page"), state.getBoolean("autoCrop"))
    }

    private fun assertCrop(expected: RectF, actual: RectF, tolerance: Float = .001f) {
        assertEquals("$lastCropGesture: left source margin", expected.left, actual.left, tolerance)
        assertEquals("$lastCropGesture: top source margin", expected.top, actual.top, tolerance)
        assertEquals("$lastCropGesture: right source margin", expected.right, actual.right, tolerance)
        assertEquals("$lastCropGesture: bottom source margin", expected.bottom, actual.bottom, tolerance)
    }

    private fun sameState(expected: ReadingState, actual: ReadingState?): Boolean = actual != null &&
        kotlin.math.abs(expected.crop.left - actual.crop.left) < .001f &&
        kotlin.math.abs(expected.crop.top - actual.crop.top) < .001f &&
        kotlin.math.abs(expected.crop.right - actual.crop.right) < .001f &&
        kotlin.math.abs(expected.crop.bottom - actual.crop.bottom) < .001f &&
        expected.copy(crop = actual.crop) == actual

    private fun assertUnchanged(expected: ReadingState, book: Book, scenario: ActivityScenario<PdfReaderActivity>) {
        assertEquals("Uncommitted editing must preserve native reading state", expected, nativeState(scenario))
        assertTrue("Uncommitted editing must preserve the stored locator", sameState(expected, savedState(book)))
    }

    private fun initialLocator(rotation: Int = 0, automatic: Boolean = false, zoom: Float = 1f,
        panX: Float = 0f, panY: Float = 0f, crop: RectF = RectF(0f, 0f, 1f, 1f)) = JSONObject().apply {
        put("format", "PDF"); put("page", 0); put("rotation", rotation); put("zoom", zoom)
        put("x", panX); put("y", panY); put("autoCrop", automatic); put("contrast", 1.0)
        put("crop", JSONArray(listOf(crop.left, crop.top, crop.right, crop.bottom)))
    }.toString()

    private fun withPdf(locator: String = initialLocator(), check: (Book, ActivityScenario<PdfReaderActivity>) -> Unit) {
        val file = File.createTempFile("crop-editor-", ".pdf", context.cacheDir)
        val document = PdfDocument()
        try {
            repeat(3) { index ->
                val page = document.startPage(PdfDocument.PageInfo.Builder(600, 800, index + 1).create())
                // Independent known margins: content occupies the central half of the source page.
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawRect(150f, 200f, 450f, 600f, Paint().apply { color = Color.BLACK })
                document.finishPage(page)
            }
            file.outputStream().use(document::writeTo)
        } finally { document.close() }
        val book = Book(title = "בדיקת חיתוך על העמוד", format = BookFormat.PDF)
        runBlocking {
            repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString(), available = true))
            repository.savePosition(book.id, locator, 1.0 / 3)
        }
        val scenario = ActivityScenario.launch<PdfReaderActivity>(Intent(context, PdfReaderActivity::class.java).putExtra("bookId", book.id))
        try {
            awaitRendered(scenario)
            compose.waitUntil(15_000) { sameState(nativeState(scenario), savedState(book)) }
            check(book, scenario)
        } finally {
            scenario.close()
            runBlocking { repository.removeBook(book.id) }
            file.delete()
        }
    }

    private fun bitmap(scenario: ActivityScenario<PdfReaderActivity>): Bitmap {
        lateinit var result: Bitmap
        scenario.onActivity { result = requireNotNull(pageView(it).image).bitmap }
        return result
    }

    private fun awaitRendered(scenario: ActivityScenario<PdfReaderActivity>, previousBitmap: Bitmap? = null) {
        compose.waitUntil(20_000) {
            var rendered = false
            scenario.onActivity { activity ->
                val current = children(activity.window.decorView).filterIsInstance<PdfPageView>().firstOrNull()?.image?.bitmap
                val job = PdfReaderActivity::class.java.getDeclaredField("renderJob").apply { isAccessible = true }.get(activity) as? Job
                rendered = current != null && !current.isRecycled && current !== previousBitmap && job?.isCompleted == true
            }
            rendered
        }
    }

    private fun openEditor(scenario: ActivityScenario<PdfReaderActivity>) {
        scenario.onActivity { activity ->
            PdfReaderActivity::class.java.getDeclaredMethod("showReaderMenu").apply { isAccessible = true }.invoke(activity)
        }
        compose.onNodeWithContentDescription("אפשרויות תצוגה").performScrollTo().performClick()
        compose.onNodeWithText("חיתוך שוליים").performScrollTo().performClick()
        awaitEditor(scenario)
    }

    private fun awaitEditor(scenario: ActivityScenario<PdfReaderActivity>) {
        var previousBounds: RectF? = null
        var stableSince = 0L
        compose.waitUntil(5_000) {
            var ready = false
            scenario.onActivity { activity ->
                val view = pageView(activity)
                val bounds = view.cropPageBounds()
                if (view.isCropEditing && bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    val now = SystemClock.uptimeMillis()
                    if (bounds != previousBounds) { previousBounds = RectF(bounds); stableSince = now }
                    ready = now - stableSince >= 150
                } else { previousBounds = null; stableSince = 0L }
            }
            ready
        }
        compose.onNodeWithText("החלת החיתוך").assertIsDisplayed()
    }

    /** Source-left becomes top/right/bottom on 90/180/270 degree page rotation. */
    private fun dragSourceLeftInward(rotation: Int, fraction: Float = .12f) {
        fun coordinate(view: View, end: Boolean): FloatArray {
            val pdf = view as PdfPageView
            assertEquals("The restored reader must use the requested page rotation", rotation, pdf.rotation)
            val frame = requireNotNull(pdf.cropDraftBounds())
            val page = requireNotNull(pdf.cropPageBounds())
            val point = when (rotation) {
                0 -> floatArrayOf(frame.left + if (end) page.width() * fraction else 0f, frame.centerY())
                90 -> floatArrayOf(frame.centerX(), frame.top + if (end) page.height() * fraction else 0f)
                180 -> floatArrayOf(frame.right - if (end) page.width() * fraction else 0f, frame.centerY())
                else -> floatArrayOf(frame.centerX(), frame.bottom - if (end) page.height() * fraction else 0f)
            }
            val origin = IntArray(2)
            view.getLocationOnScreen(origin)
            val screen = floatArrayOf(origin[0] + point[0], origin[1] + point[1])
            lastCropGesture = "rotation=$rotation fraction=$fraction page=$page frame=$frame view=${view.width}x${view.height} origin=${origin.contentToString()} ${if (end) "end" else "start"}=${screen.contentToString()}"
            android.util.Log.i("NinaCropGesture", lastCropGesture)
            return screen
        }
        onView(pageMatcher).perform(GeneralSwipeAction(Swipe.SLOW, { coordinate(it, false) }, { coordinate(it, true) }, Press.FINGER))
    }

    @Test fun draggingTheActualPageAppliesAndPersistsCropWhileResettingZoomAndPan() {
        withPdf(initialLocator(zoom = 2f, panX = .2f, panY = -.1f)) { book, scenario ->
            val original = nativeState(scenario)
            openEditor(scenario)
            dragSourceLeftInward(0)
            scenario.onActivity { assertCrop(RectF(.12f, 0f, 1f, 1f), requireNotNull(pageView(it).cropDraft), .015f) }
            assertUnchanged(original, book, scenario)
            val previousBitmap = bitmap(scenario)
            compose.onNodeWithText("החלת החיתוך").performClick()
            awaitRendered(scenario, previousBitmap)
            compose.waitUntil(15_000) { sameState(nativeState(scenario), savedState(book)) }
            scenario.onActivity { assertFalse(pageView(it).isCropEditing) }
            val applied = nativeState(scenario)
            assertCrop(RectF(.12f, 0f, 1f, 1f), applied.crop, .015f)
            assertEquals(1f, applied.zoom, 0f); assertEquals(0f, applied.panX, 0f); assertEquals(0f, applied.panY, 0f)
            assertFalse(applied.automatic)
            assertTrue(sameState(applied, savedState(book)))
        }
    }

    @Test fun screenEdgeDragsMapToTheSameSourceMarginAtEveryPageRotation() {
        for (rotation in listOf(0, 90, 180, 270)) withPdf(initialLocator(rotation = rotation)) { book, scenario ->
            val original = nativeState(scenario)
            openEditor(scenario)
            dragSourceLeftInward(rotation)
            scenario.onActivity { assertCrop(RectF(.12f, 0f, 1f, 1f), requireNotNull(pageView(it).cropDraft), .015f) }
            assertUnchanged(original, book, scenario)
            compose.onNodeWithText("ביטול").performClick()
            assertUnchanged(original, book, scenario)
        }
    }

    @Test fun cancelAndAndroidBackPreserveAutomaticCropZoomPanAndSavedLocation() {
        for (back in listOf(false, true)) withPdf(initialLocator(rotation = 90, automatic = true, zoom = 2f, panX = .2f, panY = -.1f)) { book, scenario ->
            val original = nativeState(scenario)
            openEditor(scenario)
            dragSourceLeftInward(90)
            scenario.onActivity {
                val draft = requireNotNull(pageView(it).cropDraft)
                assertTrue("$lastCropGesture: before=${original.crop} after=$draft cancelViaBack=$back", draft.left > original.crop.left + .09f)
            }
            if (back) pressBack() else compose.onNodeWithText("ביטול").performClick()
            scenario.onActivity { assertFalse(pageView(it).isCropEditing) }
            assertUnchanged(original, book, scenario)
        }
    }

    @Test fun automaticCropRemainsStagedUntilApply() {
        withPdf(initialLocator(zoom = 2f, panX = .2f)) { book, scenario ->
            val original = nativeState(scenario)
            openEditor(scenario)
            compose.onNodeWithContentDescription("כלי חיתוך").performClick()
            compose.onNodeWithText("חיתוך אוטומטי").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                var ready = false
                scenario.onActivity { ready = pageView(it).cropDraft?.left?.let { margin -> margin > .20f } == true }
                ready
            }
            scenario.onActivity { assertCrop(RectF(.235f, .235f, .765f, .765f), requireNotNull(pageView(it).cropDraft), .02f) }
            assertUnchanged(original, book, scenario)
            val previousBitmap = bitmap(scenario)
            compose.onNodeWithText("החלת החיתוך").performClick()
            awaitRendered(scenario, previousBitmap)
            compose.waitUntil(15_000) { nativeState(scenario).automatic && sameState(nativeState(scenario), savedState(book)) }
            val applied = nativeState(scenario)
            assertCrop(RectF(.235f, .235f, .765f, .765f), applied.crop, .02f)
            assertEquals(1f, applied.zoom, 0f); assertEquals(0f, applied.panX, 0f); assertEquals(0f, applied.panY, 0f)
            assertTrue(applied.automatic)
        }
    }

    @Test fun recreationRestoresTheDraftWithoutApplyingIt() {
        withPdf(initialLocator(zoom = 2f, panX = .2f, panY = -.1f)) { book, scenario ->
            val original = nativeState(scenario)
            openEditor(scenario)
            dragSourceLeftInward(0)
            val previousBitmap = bitmap(scenario)
            scenario.recreate()
            awaitRendered(scenario, previousBitmap)
            awaitEditor(scenario)
            compose.waitUntil(15_000) { sameState(original, savedState(book)) }
            scenario.onActivity { assertCrop(RectF(.12f, 0f, 1f, 1f), requireNotNull(pageView(it).cropDraft), .015f) }
            assertUnchanged(original, book, scenario)
            compose.onNodeWithText("ביטול").performClick()
            assertUnchanged(original, book, scenario)
        }
    }

    @Test fun pageTurnKeysAndReadingZoneTapsCannotNavigateWhileCropping() {
        withPdf { book, scenario ->
            val original = nativeState(scenario)
            openEditor(scenario)
            onView(pageMatcher).perform(GeneralClickAction(Tap.SINGLE, { view ->
                val origin = IntArray(2)
                view.getLocationOnScreen(origin)
                floatArrayOf(origin[0] + view.width * .95f, origin[1] + view.height * .5f)
            }, Press.FINGER), pressKey(KeyEvent.KEYCODE_PAGE_DOWN), pressKey(KeyEvent.KEYCODE_VOLUME_DOWN))
            SystemClock.sleep(ViewConfiguration.getDoubleTapTimeout().toLong() + 50)
            assertUnchanged(original, book, scenario)
            scenario.onActivity { assertTrue(pageView(it).isCropEditing) }
            compose.onNodeWithText("ביטול").performClick()
        }
    }
}
