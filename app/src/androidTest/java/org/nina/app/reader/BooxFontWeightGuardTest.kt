package org.nina.app.reader

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.app.fonts.BooxFontWeightGuard
import org.nina.app.MainActivity

@RunWith(AndroidJUnit4::class)
class BooxFontWeightGuardTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val vendorRules = """
        * { font-weight:900!important }
        a, a * { font-weight:900!important }
        input, select, option, button, textarea { font-weight:900!important }
        input[type="button"], input[type="submit"], input[type="reset"], input[type="image"] { font-weight:900!important }
        p { color:rgb(1,2,3)!important }
    """.trimIndent()

    private fun evaluate(view: WebView, script: String): String {
        val result = AtomicReference("")
        val done = CountDownLatch(1)
        instrumentation.runOnMainSync { view.evaluateJavascript(script) { result.set(it); done.countDown() } }
        assertTrue("WebView script must finish", done.await(5, TimeUnit.SECONDS))
        return result.get()
    }

    private fun styles(view: WebView): JSONObject {
        val raw = evaluate(view, """
            JSON.stringify({regular:getComputedStyle(document.querySelector('#regular')).fontWeight,
              span:getComputedStyle(document.querySelector('#span')).fontWeight,
              strong:getComputedStyle(document.querySelector('strong')).fontWeight,
              publisher:getComputedStyle(document.querySelector('#publisher')).fontWeight,
              color:getComputedStyle(document.querySelector('#regular')).color})
        """.trimIndent())
        return JSONObject(JSONArray("[$raw]").getString(0))
    }

    @Test fun removesOnlyTheProvenVendorWeightOverrideAndHandlesLaterInjection() {
        val loaded = CountDownLatch(1)
        lateinit var view: WebView
        instrumentation.runOnMainSync {
            view = WebView(instrumentation.targetContext).apply {
                settings.javaScriptEnabled = true
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) { loaded.countDown() }
                }
                loadDataWithBaseURL("https://nina.invalid/", """
                    <html style="font-weight:400"><head><style>
                    strong{font-weight:700}#publisher{font-weight:900!important}
                    </style></head><body><p id="regular">טקסט <span id="span">רגיל</span> <strong>מודגש</strong></p>
                    <p id="publisher">Publisher emphasis</p></body></html>
                """.trimIndent(), "text/html", "UTF-8", null)
            }
        }
        try {
            assertTrue("Synthetic document must load", loaded.await(10, TimeUnit.SECONDS))
            val injection = "var s=document.createElement('style');s.textContent=${JSONObject.quote(vendorRules)};document.head.appendChild(s);"
            evaluate(view, injection)
            assertEquals("900", styles(view).getString("regular"))
            evaluate(view, BooxFontWeightGuard.script)
            fun assertWeights(weight: String) {
                val result = styles(view)
                assertEquals(weight, result.getString("regular"))
                assertEquals(weight, result.getString("span"))
                assertEquals("700", result.getString("strong"))
                assertEquals("900", result.getString("publisher"))
                assertEquals("rgb(1, 2, 3)", result.getString("color"))
            }
            assertWeights("400")
            evaluate(view, "document.documentElement.style.fontWeight='300';$injection")
            assertWeights("300")
            evaluate(view, "document.documentElement.style.fontWeight='700';$injection")
            assertWeights("700")
            evaluate(view, BooxFontWeightGuard.script)
            assertWeights("700")
        } finally { instrumentation.runOnMainSync { view.destroy() } }
    }

    @Test fun documentStartGuardKeepsInitialAndChangedFontFramesRegularWithContentScriptsBlocked() {
        assumeTrue(WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
        val scenario = ActivityScenario.launch<MainActivity>(android.content.Intent(instrumentation.targetContext, MainActivity::class.java))
        val loaded = CountDownLatch(1)
        lateinit var view: WebView
        scenario.onActivity { activity ->
            view = WebView(activity).apply {
                settings.javaScriptEnabled = true
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) { loaded.countDown() }
                }
            }
            activity.setContentView(view)
            WebViewCompat.addDocumentStartJavaScript(view, BooxFontWeightGuard.documentStartScript(auditFrames = true), setOf("https://nina.invalid"))
            view.loadDataWithBaseURL("https://nina.invalid/", """
                <html style="font-weight:400"><head>
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'none'"/>
                <style>strong{font-weight:700}#publisher{font-weight:900!important}</style><style>$vendorRules</style>
                </head><body><p id="regular" class="calibre1">טקסט <span id="span">רגיל</span> <strong>מודגש</strong></p>
                <p id="publisher">Publisher emphasis</p></body></html>
            """.trimIndent(), "text/html", "UTF-8", null)
        }
        fun assertFrames(weight: String) {
            val deadline = android.os.SystemClock.elapsedRealtime() + 5_000
            var audit = JSONObject()
            do {
                val raw = evaluate(view, "JSON.stringify(window.ninaBooxFrameAudit&&window.ninaBooxFrameAudit.state)")
                audit = JSONObject(JSONArray("[$raw]").getString(0))
                if (audit.optInt("frames") >= 3) break
                Thread.sleep(50)
            } while (android.os.SystemClock.elapsedRealtime() < deadline)
            assertTrue("Must inspect initial browser animation frames", audit.getInt("frames") >= 3)
            assertEquals("No frame may paint the vendor's heavier weight", 0, audit.getInt("badFrames"))
            val result = styles(view)
            assertEquals(weight, result.getString("regular"))
            assertEquals(weight, result.getString("span"))
            assertEquals("700", result.getString("strong"))
            assertEquals("900", result.getString("publisher"))
        }
        try {
            assertTrue("Synthetic document must load", loaded.await(10, TimeUnit.SECONDS))
            assertFrames("400")
            for (weight in listOf("300", "700")) {
                evaluate(view, """
                    window.ninaBooxFrameAudit.start();document.documentElement.style.fontWeight='$weight';
                    var s=document.createElement('style');s.textContent=${JSONObject.quote(vendorRules)};document.head.appendChild(s);
                """.trimIndent())
                assertFrames(weight)
            }
        } finally {
            scenario.onActivity { view.destroy() }
            scenario.close()
        }
    }
}
