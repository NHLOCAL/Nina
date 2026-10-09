package org.nina.app.reader

import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.core.content.res.ResourcesCompat
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.nina.app.NinaApplication
import org.nina.app.TextReaderActivity
import org.nina.app.fonts.FontCatalog
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.FileSource
import org.readium.r2.navigator.epub.EpubNavigatorFragment

@RunWith(AndroidJUnit4::class)
class ReaderFontsTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val repository get() = (context.applicationContext as NinaApplication).repository
    private val sample = "בְּרֵאשִׁית֑ שָׁלוֹם עולם Nina 123"

    private fun awaitCondition(condition: () -> Boolean) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 15_000
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            Thread.sleep(100)
        }
        fail("Bundled font or reading anchor was not ready within 15 seconds")
    }

    private fun children(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(children(view.getChildAt(index)))
    }

    private fun updateFont(id: String) = runBlocking {
        repository.updateSettings(repository.settings.value.copy(fontFamily = id))
        withTimeout(5000) { repository.settings.first { it.fontFamily == id } }
    }

    private fun decode(raw: String): JSONObject = runCatching { JSONObject(JSONArray("[$raw]").getString(0)) }.getOrDefault(JSONObject())

    private fun probeScript(): String {
        val families = JSONArray(FontCatalog.choices.map { it.cssFamily }).toString()
        val text = JSONObject.quote(sample)
        return """
            (function(){
              if(!document.body)return JSON.stringify({});
              if(!window.ninaFontTestStarted){
                window.ninaFontTestStarted=true;
                Promise.all($families.map(function(f){return document.fonts.load('400 22px "'+f+'"',$text).then(function(faces){return {family:f,loaded:faces.length>0&&faces.every(function(face){return face.status==='loaded';})};});}))
                  .then(function(faces){window.ninaFontTestResult=faces;})
                  .catch(function(error){window.ninaFontTestError=String(error);});
              }
              var element=document.querySelector('p')||document.body,css=getComputedStyle(element);
              return JSON.stringify({faces:window.ninaFontTestResult||[],error:window.ninaFontTestError||'',family:css.fontFamily,weight:css.fontWeight,text:document.body.textContent});
            })()
        """.trimIndent()
    }

    private fun fullyLoaded(result: JSONObject, family: String, weight: Int = 400): Boolean {
        if (result.optString("error").isNotBlank()) fail(result.optString("error"))
        val faces = result.optJSONArray("faces") ?: return false
        return faces.length() == 6 && (0 until faces.length()).all { faces.getJSONObject(it).optBoolean("loaded") }
            && result.optString("family").contains(family) && result.optString("weight") == weight.toString()
    }

    @Test fun sixDistinctFontsLoadFromBundledBytesWithHebrewAndLegacyAliases() {
        assertEquals(6, FontCatalog.choices.size)
        assertEquals(6, FontCatalog.choices.map { it.resourceId }.distinct().size)
        assertEquals("david-libre", FontCatalog.resolve("serif").id)
        assertEquals("heebo", FontCatalog.resolve("sans-serif").id)
        assertEquals("frank-ruhl-libre", FontCatalog.resolve("Frank Ruhl Libre").id)
        FontCatalog.choices.forEach { font ->
            context.assets.open(font.assetPath).use { assertTrue(it.readBytes().size > 50_000) }
            assertNotNull(ResourcesCompat.getFont(context, font.resourceId))
            val face = FontCatalog.androidTypeface(context, font.id)
            assertNotEquals(Typeface.DEFAULT, face)
            assertEquals(400, face.weight)
            val paint = Paint().apply { typeface = face; textSize = 28f }
            listOf("ש", "ל", "ו", "ם", "ָ", "ׁ", "N", "1").forEach { glyph -> assertTrue("${font.id}: $glyph", paint.hasGlyph(glyph)) }
            assertTrue(paint.measureText(sample) > 0f)
            assertNotNull(FontCatalog.composeFamily(font.id))
        }
        assertNull(FontCatalog.webFontResponse(context, Uri.parse("https://other.invalid/fonts/heebo.ttf")))
        assertNull(FontCatalog.webFontResponse(context, Uri.parse("https://nina.invalid/fonts/../heebo.ttf")))
    }

    @Test fun epubLoadsAllSixRealWebFontsAndRestoresTheChosenFace() {
        val previous = repository.settings.value
        runBlocking {
            repository.updateSettings(previous.copy(contrast = 2f, fontWeight = 400))
            withTimeout(5_000) { repository.settings.first { it.contrast == 2f && it.fontWeight == 400 } }
        }
        updateFont("heebo")
        val file = File(context.cacheDir, "font-hebrew.epub")
        instrumentation.context.assets.open("hebrew.epub").use { input -> file.outputStream().use { input.copyTo(it) } }
        val book = Book(title = "Original EPUB font test", format = BookFormat.EPUB, contentVersion = "original-font-test")
        runBlocking { repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString())) }
        val scenario = ActivityScenario.launch<EpubReaderActivity>(Intent(context, EpubReaderActivity::class.java).putExtra("bookId", book.id))
        val result = AtomicReference(JSONObject())
        fun checkFont(id: String, weight: Int = 400) { try { awaitCondition {
            scenario.onActivity { activity ->
                val nav = activity.supportFragmentManager.findFragmentByTag("epub") as? EpubNavigatorFragment
                nav?.view?.let { root -> children(root).filterIsInstance<WebView>().forEach { web ->
                    web.evaluateJavascript(probeScript()) { raw -> val probe = decode(raw); if (probe.optString("text").contains("Nina 123")) result.set(probe) }
                } }
            }
            fullyLoaded(result.get(), FontCatalog.resolve(id).cssFamily, weight)
        } } catch (failure: AssertionError) { android.util.Log.e("NinaFontProbe", "expectedFont=$id storedFont=${repository.settings.value.fontFamily} webProbe=${result.get()}"); throw failure } }
        try {
            checkFont("heebo")
            assertTrue(result.get().optString("text").contains("שָׁלוֹם"))
            updateFont("frank-ruhl-libre")
            checkFont("frank-ruhl-libre")
            FontCatalog.choices.forEach { font ->
                updateFont(font.id)
                checkFont(font.id)
                assertEquals(2f, runBlocking { repository.snapshot().settings.contrast }, 0f)
            }
            runBlocking {
                repository.updateSettings(repository.settings.value.copy(fontWeight = 700))
                withTimeout(5_000) { repository.settings.first { it.fontWeight == 700 } }
            }
            updateFont("heebo"); checkFont("heebo", 700)
            updateFont("frank-ruhl-libre"); checkFont("frank-ruhl-libre", 700)
            runBlocking {
                repository.updateSettings(repository.settings.value.copy(fontWeight = 400))
                withTimeout(5_000) { repository.settings.first { it.fontWeight == 400 } }
            }
            checkFont("frank-ruhl-libre")
            scenario.recreate(); result.set(JSONObject())
            checkFont("frank-ruhl-libre")
            assertEquals("frank-ruhl-libre", runBlocking { repository.snapshot().settings.fontFamily })
        } finally {
            scenario.close()
            runBlocking { repository.updateSettings(previous); repository.removeBook(book.id) }
            file.delete()
        }
    }

    @Test fun txtUsesBundledFontsAndPreservesTheSamePassageAfterFontSwitchAndRecreation() {
        val previous = repository.settings.value
        updateFont("heebo")
        val file = File(context.cacheDir, "original-font-text.txt").apply {
            writeText((0 until 100).joinToString("\n\n") { "פסקה $it: $sample. קוראים בעברית ובאנגלית בלי לשנות את התווים" }, Charsets.UTF_8)
        }
        val book = Book(title = "Original text font test", format = BookFormat.TXT, contentVersion = "original-font-text")
        runBlocking { repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString())) }
        val scenario = ActivityScenario.launch<TextReaderActivity>(Intent(context, TextReaderActivity::class.java).putExtra("bookId", book.id))
        val result = AtomicReference(JSONObject())
        fun checkFont(id: String) { awaitCondition {
            scenario.onActivity { activity -> children(activity.window.decorView).filterIsInstance<WebView>().forEach { web ->
                web.evaluateJavascript(probeScript()) { result.set(decode(it)) }
            } }
            fullyLoaded(result.get(), FontCatalog.resolve(id).cssFamily)
        } }
        try {
            checkFont("heebo")
            assertTrue(result.get().optString("text").contains(sample))
            scenario.onActivity { activity -> children(activity.window.decorView).filterIsInstance<WebView>().first()
                .evaluateJavascript("window.scrollTo(0,1500)", null) }
            var anchor = JSONObject()
            awaitCondition {
                anchor = runBlocking { repository.position(book.id) }?.locator?.let(::JSONObject) ?: JSONObject()
                anchor.optDouble("scroll", 0.0) in 1490.0..1510.0 && anchor.optInt("start", 0) > 0 && anchor.optString("quote").isNotBlank()
            }
            try { onView(isAssignableFrom(WebView::class.java)).perform(click()) }
            catch (failure: Exception) {
                scenario.onActivity { android.util.Log.i("NinaFontProbe", "readerFocus=${it.window.decorView.hasWindowFocus()} finishing=${it.isFinishing}") }
                val root = instrumentation.uiAutomation.rootInActiveWindow
                android.util.Log.i("NinaFontProbe", "activeWindow=${root?.packageName} class=${root?.className}")
                instrumentation.uiAutomation.executeShellCommand("screencap -p /sdcard/Download/nina-font-probe.png").use { descriptor -> java.io.FileInputStream(descriptor.fileDescriptor).use { it.readBytes() } }
                throw failure
            }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("תצוגה").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("תצוגה").performClick()
            compose.onNodeWithText("גופן").performScrollTo().performClick()
            onView(withText("נוטו סריף עברי")).perform(click())
            result.set(JSONObject()); checkFont("noto-serif-hebrew")
            fun checkAnchor() {
              val visible = AtomicReference(false)
              val lastTop = AtomicReference(Double.NaN)
              var lastSaved = JSONObject()
              try { awaitCondition {
                scenario.onActivity { activity -> children(activity.window.decorView).filterIsInstance<WebView>().first()
                    .evaluateJavascript("JSON.stringify({top:ninaRange(${anchor.optInt("start")},${anchor.optInt("start") + 1}).getBoundingClientRect().top})") { raw ->
                        val top = decode(raw).optDouble("top", -1.0)
                        lastTop.set(top)
                        visible.set(top in 0.0..48.0)
                    } }
                val saved = runBlocking { repository.position(book.id) }?.locator?.let(::JSONObject) ?: JSONObject()
                lastSaved = saved
                visible.get() && saved.optInt("start", -1) == anchor.optInt("start") && saved.optString("quote") == anchor.optString("quote")
              } } catch (failure: AssertionError) {
                android.util.Log.e("NinaFontProbe", "anchor expected=${anchor.optInt("start")} saved=${lastSaved.optInt("start")} top=${lastTop.get()} quoteMatch=${lastSaved.optString("quote") == anchor.optString("quote")}")
                throw failure
              }
            }
            checkAnchor()
            scenario.recreate(); result.set(JSONObject()); checkFont("noto-serif-hebrew"); checkAnchor()
        } finally {
            scenario.close()
            runBlocking { repository.updateSettings(previous); repository.removeBook(book.id) }
            file.delete()
        }
    }
}
