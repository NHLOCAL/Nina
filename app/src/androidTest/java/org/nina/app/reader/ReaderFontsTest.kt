package org.nina.app.reader

import android.content.Intent
import android.graphics.Paint
import android.graphics.Bitmap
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
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.nina.app.NinaApplication
import org.nina.app.TextReaderActivity
import org.nina.app.fonts.FontCatalog
import org.nina.core.Book
import org.nina.core.BookFormat
import org.nina.core.FileSource
import org.nina.core.ReaderSettings
import org.readium.r2.navigator.epub.EpubNavigatorFragment

@RunWith(AndroidJUnit4::class)
class ReaderFontsTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val repository get() = (context.applicationContext as NinaApplication).repository
    private val sample = "בְּרֵאשִׁית֑ שָׁלוֹם עולם Nina 123"

    private fun originalSettings(): ReaderSettings {
        val path = InstrumentationRegistry.getArguments().getString("restoreSettingsPath")
        return if (path != null) Json.decodeFromString(File(path).readText(Charsets.UTF_8))
        else runBlocking { repository.snapshot().settings }
    }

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

    /** Report styles and original sample raster metrics without exposing publication text. */
    private fun weightProbeScript(): String {
        val text = JSONObject.quote(sample)
        return """
            (function(){
              var p=document.querySelector('p.calibre1')||document.querySelector('p');
              if(!p)return JSON.stringify({});
              var css=getComputedStyle(p),key=css.fontFamily+'|'+css.fontWeight;
              if(window.ninaWeightProbeKey!==key){
                window.ninaWeightProbeKey=key;window.ninaWeightInk=null;
                Promise.all([300,400,700].map(function(weight){
                  return document.fonts.load(weight+' 38px '+css.fontFamily,$text).then(function(){
                    var c=document.createElement('canvas');c.width=900;c.height=70;
                    var ctx=c.getContext('2d');ctx.font=weight+' 38px '+css.fontFamily;
                    ctx.fillText($text,10,50);
                    var pixels=ctx.getImageData(0,0,c.width,c.height).data,ink=0;
                    for(var i=3;i<pixels.length;i+=4)ink+=pixels[i]/255;
                    return {weight:weight,ink:Math.round(ink)};
                  });
                })).then(function(ink){if(window.ninaWeightProbeKey===key)window.ninaWeightInk=ink;});
              }
              function style(node){if(!node)return null;var s=getComputedStyle(node);return {
                tag:node.tagName,classes:node.className,family:s.fontFamily,weight:s.fontWeight,
                variation:s.fontVariationSettings,stroke:s.webkitTextStrokeWidth,synthesis:s.fontSynthesis};}
              function weights(selector){var counts={};Array.from(document.querySelectorAll(selector)).forEach(function(node){
                var w=getComputedStyle(node).fontWeight;counts[w]=(counts[w]||0)+1;});return counts;}
              var weightRules=[];Array.from(document.styleSheets).forEach(function(sheet){try{
                Array.from(sheet.cssRules||[]).forEach(function(rule){if(rule.style&&(rule.style.fontWeight||rule.style.fontVariationSettings))
                  weightRules.push({selector:rule.selectorText,weight:rule.style.fontWeight,priority:rule.style.getPropertyPriority('font-weight'),
                    variation:rule.style.fontVariationSettings,href:sheet.href,ownerTag:sheet.ownerNode&&sheet.ownerNode.tagName,
                    ownerId:sheet.ownerNode&&sheet.ownerNode.id,ownerClass:sheet.ownerNode&&sheet.ownerNode.className});});}catch(ignore){}});
              return JSON.stringify({resource:location.href,guardInstalled:!!window.ninaBooxFontWeightGuard,frameAudit:window.ninaBooxFrameAudit&&window.ninaBooxFrameAudit.state,
                root:style(document.documentElement),rootInline:document.documentElement.getAttribute('style'),
                bodyInline:document.body.getAttribute('style'),weightRules:weightRules,body:style(document.body),paragraph:style(p),
                span:style(p.querySelector('span')),strong:style(document.querySelector('strong')),
                paragraphWeights:weights('p.calibre1'),spanWeights:weights('p.calibre1 span'),
                strongWeights:weights('strong'),ink:window.ninaWeightInk||[]});
            })()
        """.trimIndent()
    }

    /** Optional local diagnosis: pass epubPath and the regular-text resource in epubHref. */
    @Test fun externalEpubPreservesRegularParagraphsAndSemanticEmphasisAcrossFontChanges() {
        val arguments = InstrumentationRegistry.getArguments()
        val path = arguments.getString("epubPath")
        val href = arguments.getString("epubHref")
        assumeTrue("Supply epubPath and epubHref to inspect a local publication", path != null && href != null)
        val file = File(path!!)
        assertTrue("External EPUB must be readable by the app", file.isFile && file.canRead())
        val previous = originalSettings()
        runBlocking {
            repository.updateSettings(previous.copy(fontFamily = "heebo", fontWeight = 400))
            withTimeout(5_000) { repository.settings.first { it.fontFamily == "heebo" && it.fontWeight == 400 } }
        }
        val book = Book(title = "External font regression", format = BookFormat.EPUB, contentVersion = "external-font-regression")
        runBlocking { repository.addImported(book, FileSource(bookId = book.id, uri = Uri.fromFile(file).toString())) }
        val progression = arguments.getString("epubProgression")?.toDouble()?.coerceIn(0.0, 1.0) ?: 0.1
        val locator = JSONObject().put("href", href).put("type", "application/xhtml+xml")
            .put("locations", JSONObject().put("progression", progression)).toString()
        val scenario = ActivityScenario.launch<EpubReaderActivity>(Intent(context, EpubReaderActivity::class.java)
            .putExtra("bookId", book.id).putExtra("locator", locator).putExtra("auditFontFrames", true))
        val result = AtomicReference(JSONObject())
        try {
            val nativeHooks = WebView::class.java.methods.map { it.name }.filter { name ->
                listOf("contrast", "weight", "bold", "optimi").any { name.contains(it, ignoreCase = true) }
            }.distinct()
            android.util.Log.i("NinaExternalFontProbe", "nativeHooks=$nativeHooks")
            FontCatalog.choices.forEachIndexed { fontIndex, font ->
                if (fontIndex > 0) scenario.onActivity { activity ->
                    val nav = activity.supportFragmentManager.findFragmentByTag("epub") as? EpubNavigatorFragment
                    nav?.view?.let { root -> children(root).filterIsInstance<WebView>().forEach { web ->
                        web.evaluateJavascript("window.ninaBooxFrameAudit&&window.ninaBooxFrameAudit.start()", null)
                    } }
                }
                updateFont(font.id)
                result.set(JSONObject())
                try { awaitCondition {
                    scenario.onActivity { activity ->
                        val nav = activity.supportFragmentManager.findFragmentByTag("epub") as? EpubNavigatorFragment
                        nav?.view?.let { root -> children(root).filterIsInstance<WebView>().forEach { web ->
                            web.evaluateJavascript(weightProbeScript()) { raw ->
                                val probe = decode(raw)
                                if (probe.optString("resource").contains(href!!)) result.set(probe)
                            }
                        } }
                    }
                    val probe = result.get()
                    probe.optJSONObject("paragraph")?.optString("family")?.contains(font.cssFamily) == true &&
                        probe.optJSONArray("ink")?.length() == 3 &&
                        (!android.os.Build.MANUFACTURER.equals("ONYX", ignoreCase = true) ||
                            (probe.optJSONObject("frameAudit")?.optInt("frames") ?: 0) > 0)
                } } catch (failure: AssertionError) {
                    result.get().toString().chunked(3_000).forEachIndexed { index, part ->
                        android.util.Log.e("NinaExternalFontProbe", "timeout font=${font.id} settingsWeight=${repository.settings.value.fontWeight} part=$index probe=$part")
                    }
                    throw failure
                }
                val probe = result.get()
                probe.toString().chunked(3_000).forEachIndexed { index, part ->
                    android.util.Log.i("NinaExternalFontProbe", "font=${font.id} settingsWeight=${repository.settings.value.fontWeight} part=$index probe=$part")
                }
                if (arguments.getString("captureFontScreenshots") == "true") {
                    instrumentation.uiAutomation.takeScreenshot()?.let { screenshot ->
                        try { File(context.cacheDir, "nina-font-${font.id}.png").outputStream().use {
                            screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                        } } finally { screenshot.recycle() }
                    }
                }
                val paragraph = probe.getJSONObject("paragraph")
                assertEquals("Regular paragraph weight for ${font.id}", "400", paragraph.getString("weight"))
                assertEquals("Regular paragraph must not force a heavier variable-font axis", "normal", paragraph.getString("variation"))
                assertEquals("Regular paragraph must not add stroke weight", "0px", paragraph.getString("stroke"))
                if (android.os.Build.MANUFACTURER.equals("ONYX", ignoreCase = true)) {
                    assertTrue("Guard must be installed before publication frames", probe.getBoolean("guardInstalled"))
                    val audit = probe.getJSONObject("frameAudit")
                    assertTrue("Must sample rendered font frames", audit.getInt("frames") > 0)
                    assertEquals("Initial load and font swaps must not paint a heavier paragraph", 0, audit.getInt("badFrames"))
                }
                probe.optJSONObject("strong")?.let { strong ->
                    assertTrue("Semantic emphasis must remain bold", strong.getString("weight").toInt() >= 600)
                }
            }
        } finally {
            scenario.close()
            runBlocking { repository.updateSettings(previous); repository.removeBook(book.id) }
        }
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
        val previous = originalSettings()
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
        val previous = originalSettings()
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
        fun checkReadingMeasure() {
            val measure = AtomicReference(JSONObject())
            awaitCondition {
                scenario.onActivity { activity -> children(activity.window.decorView).filterIsInstance<WebView>().first()
                    .evaluateJavascript("""JSON.stringify((function(){var t=document.getElementById('text'),r=t.getBoundingClientRect();return {width:r.width,left:r.left,right:window.innerWidth-r.right,font:parseFloat(getComputedStyle(t).fontSize),viewport:window.innerWidth,scroll:document.documentElement.scrollWidth};})())""") {
                        measure.set(decode(it))
                    }
                }
                measure.get().optDouble("width") > 0
            }
            val layout = measure.get()
            assertTrue("Long lines must stay readable on large e-readers", layout.getDouble("width") <= 36 * layout.getDouble("font"))
            assertEquals("Reading measure must be centered in both directions", layout.getDouble("left"), layout.getDouble("right"), 2.0)
            assertTrue("Reading must not scroll horizontally", layout.getDouble("scroll") <= layout.getDouble("viewport") + 1)
        }
        try {
            checkFont("heebo")
            checkReadingMeasure()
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
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("גופן").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("גופן").performClick()
            compose.onNodeWithText("נוטו סריף עברי").performScrollTo().assertIsDisplayed().performClick()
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
            scenario.recreate(); result.set(JSONObject()); checkFont("noto-serif-hebrew"); checkAnchor(); checkReadingMeasure()
        } finally {
            scenario.close()
            runBlocking { repository.updateSettings(previous); repository.removeBook(book.id) }
            file.delete()
        }
    }
}
