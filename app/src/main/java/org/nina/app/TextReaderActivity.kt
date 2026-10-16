package org.nina.app

import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.webkit.*
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.nio.charset.CharacterCodingException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.nina.app.documents.Documents
import org.nina.app.documents.DocumentContent
import org.nina.app.reader.TrackedReaderActivity
import org.nina.app.reader.ReaderJumpControl
import org.nina.app.fonts.FontCatalog
import org.nina.app.fonts.BooxFontWeightGuard
import org.nina.app.ui.ReadingAppearanceControls
import org.nina.app.ui.mergeReadingAppearanceChange
import org.nina.core.*
import kotlin.math.roundToInt

class TextReaderActivity : TrackedReaderActivity() {
    private lateinit var web: WebView
    private lateinit var source: Uri
    private var document: DocumentContent? = null
    private var encoding = "UTF-8"
    private var domText = ""
    private var pageLoaded = false
    private var renderedSettings = ReaderSettings()
    private var pinnedAnchor: JSONObject? = null
    private var fontGeneration = 0
    private val settingsUpdates = Mutex()
    private val history = ArrayDeque<String>()
    private var touchX = 0f; private var touchY = 0f; private var touchTime = 0L

    override suspend fun openReader(uri: String) {
        source = Uri.parse(uri)
        web = object : WebView(this) {
            override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? = super.startActionMode(selectionCallback, type)
            override fun startActionMode(callback: ActionMode.Callback): ActionMode? = super.startActionMode(selectionCallback)
        }.apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true // Only bundled helpers; content scripts blocked by CSP.
            if (Build.MANUFACTURER.equals("ONYX", ignoreCase = true) &&
                WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(this, BooxFontWeightGuard.script, setOf("https://nina.invalid"))
            }
            settings.allowFileAccess = false; settings.allowContentAccess = false
            settings.blockNetworkLoads = true; settings.domStorageEnabled = false
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            settings.setSupportZoom(false)
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                    request?.url?.let { FontCatalog.webFontResponse(this@TextReaderActivity, it) }
                        ?: super.shouldInterceptRequest(view, request)
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (Build.MANUFACTURER.equals("ONYX", ignoreCase = true)) {
                        evaluateJavascript(BooxFontWeightGuard.script, null)
                    }
                    val generation = fontGeneration
                    evaluateJavascript(HELPERS) {
                        val family = FontCatalog.resolve(renderedSettings.fontFamily).cssFamily
                        val request = JSONObject.quote("400 22px \"$family\"")
                        evaluateJavascript("window.ninaFontsReady=false;document.fonts.load($request,'שָׁלוֹם Nina 123').then(function(){return document.fonts.ready;}).then(function(){window.ninaFontsReady=true;}).catch(function(){window.ninaFontsReady=true;});", null)
                        awaitFontLayout(generation) {
                        evaluateJavascript("document.getElementById('text').textContent") { raw ->
                            domText = decodeString(raw); pageLoaded = true
                            initialLocator?.takeIf { it.isNotBlank() }?.let { goTo(it, false) }
                            refreshHighlights(); saveLocation()
                        }
                        }
                    }
                }
            }
            setOnScrollChangeListener { _, _, _, _, _ -> if (pageLoaded) saveLocation() }
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { touchX = event.x; touchY = event.y; touchTime = event.eventTime; activity() }
                    MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(event.y - touchY) > 20) pinnedAnchor = null
                    MotionEvent.ACTION_UP -> if (event.eventTime - touchTime < 300 && kotlin.math.abs(event.x - touchX) < 20 && kotlin.math.abs(event.y - touchY) < 20) tapAt(event.x, width)
                }
                false
            }
        }
        setReaderContent(web)
        loadDocument()
    }

    private suspend fun loadDocument() {
        val parsed = try { withContext(Dispatchers.IO) {
            if (book?.format == BookFormat.DOCX) Documents.docx(this@TextReaderActivity, source) else Documents.txt(this@TextReaderActivity, source, encoding)
        } } catch (invalidEncoding: CharacterCodingException) {
            AlertDialog.Builder(this).setTitle("קידוד הטקסט אינו מתאים").setMessage("בחרו קידוד אחר כדי לקרוא את הקובץ בלי לשנות אותו")
                .setPositiveButton("בחירת קידוד") { _, _ -> encodingDialog() }.setNegativeButton("חזרה לספרייה") { _, _ -> finish() }.show(); return
        }
        document = parsed; displayDocument(repository.snapshot().settings)
        if (parsed.warnings.isNotEmpty()) AlertDialog.Builder(this).setTitle("תצוגת DOCX").setMessage(parsed.warnings.joinToString("\n") + "\nקובץ המקור לא השתנה") .setPositiveButton("המשך קריאה", null).show()
    }

    private fun displayDocument(settings: ReaderSettings = renderedSettings) {
        val parsed = document ?: return
        renderedSettings = settings
        val direction = when (book?.direction) { "ltr" -> "ltr"; "rtl" -> "rtl"; else -> "auto" }
        val family = FontCatalog.cssFamilyStack(settings.fontFamily)
        val align = when (settings.alignment) { "justify" -> "justify"; "center" -> "center"; else -> "start" }
        val html = """<!doctype html><html lang="he" dir="$direction"><head><meta name="viewport" content="width=device-width, initial-scale=1"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'none'; font-src 'self'"><style>${FontCatalog.webFontCss()}html{background:#fff;color:#111}body{margin:0;padding:${settings.marginsDp}px;font-family:$family;font-weight:${settings.fontWeight.coerceIn(100, 900)};font-size:${settings.fontSizeSp}px;line-height:${settings.lineHeight};text-align:$align}#text{max-width:34em;margin-left:auto;margin-right:auto;overflow-wrap:anywhere}p{margin:0;margin-block-end:1.25em}h1,h2,h3,h4,h5,h6{line-height:1.3;margin-block-start:1.75em;margin-block-end:0.75em}#text>:first-child{margin-block-start:0}#marks{pointer-events:none;position:absolute;inset:0}#marks div{position:absolute;background:rgba(70,70,70,.18);border-bottom:1px solid #555}::selection{background:#bbb;color:#111}</style></head><body><main id="text">${parsed.html}</main><div id="marks" aria-hidden="true"></div></body></html>"""
        pageLoaded = false
        fontGeneration++
        web.loadDataWithBaseURL("https://nina.invalid/", html, "text/html", "UTF-8", null)
    }

    private fun awaitFontLayout(generation: Int, onReady: () -> Unit) {
        if (generation != fontGeneration || isDestroyed || isFinishing) return
        web.evaluateJavascript("window.ninaFontsReady===true") { ready ->
            if (generation != fontGeneration || isDestroyed || isFinishing) return@evaluateJavascript
            if (ready == "true") onReady() else web.postDelayed({ awaitFontLayout(generation, onReady) }, 25)
        }
    }

    override fun turnPage(forward: Boolean) {
        pinnedAnchor = null
        activity()
        // Read the DOM anchor after its scroll changes, rather than before WebView synchronizes native scrolling.
        web.evaluateJavascript("window.scrollBy(0, ${if (forward) 1 else -1} * Math.max(1, window.innerHeight - 32));") {
            if (!isDestroyed && !isFinishing) {
                eink.pageTurn(repository.settings.value.refreshEveryPages)
                saveLocation()
            }
        }
    }

    private fun saveLocation() {
        if (!pageLoaded) return
        web.evaluateJavascript("JSON.stringify(Object.assign({scroll:window.scrollY,extent:Math.max(1,document.documentElement.scrollHeight-window.innerHeight),chapter:ninaVisibleChapter()},ninaVisibleAnchor()))") { result ->
            val data = runCatching { JSONObject(decodeString(result)) }.getOrNull() ?: return@evaluateJavascript
            val logical = pinnedAnchor ?: data
            val ratio = if (logical.has("start") && domText.isNotEmpty()) (logical.optInt("start").toDouble() / domText.length).coerceIn(0.0, 1.0)
                else (data.optDouble("scroll") / data.optDouble("extent", 1.0)).coerceIn(0.0, 1.0)
            val locator = JSONObject().put("kind", "text").put("scroll", data.optDouble("scroll")).put("progression", ratio)
            if (logical.has("start")) locator.put("start", logical.optInt("start")).put("end", logical.optInt("end", logical.optInt("start") + 1))
                .put("quote", logical.optString("quote").ifBlank { domText.substring(logical.optInt("start").coerceIn(0, domText.length), (logical.optInt("start") + 80).coerceIn(0, domText.length)) })
            locationChanged(locator.toString(), ratio)
            updateReadingStatus(chapter = data.optString("chapter"))
        }
    }

    private fun goTo(raw: String, remember: Boolean = true) {
        val data = runCatching { JSONObject(raw) }.getOrNull() ?: return
        pinnedAnchor = data.takeIf { it.has("start") }
        if (remember && currentLocator.isNotBlank()) { history.addLast(currentLocator); returnLocator = currentLocator }
        activity()
        if (data.has("start")) web.evaluateJavascript("ninaGo(${data.optInt("start")},${data.optInt("end", data.optInt("start") + 1)})", null)
        else web.evaluateJavascript("window.scrollTo(0,${data.optDouble("scroll", 0.0).coerceAtLeast(0.0)})", null)
    }
    override fun returnFromNavigation(): Boolean = history.removeLastOrNull()?.let {
        returnLocator = history.lastOrNull(); goTo(it, false); true
    } ?: false

    private fun savedStart(locator: String) = runCatching { JSONObject(locator) }.getOrNull()
        ?.takeIf { it.has("start") }?.optInt("start")

    /** A bookmark matches when its anchor lies within the first lines of the visible passage. */
    override fun sameLocation(saved: String, current: String): Boolean {
        val a = savedStart(saved) ?: return false
        val b = savedStart(current) ?: return false
        return kotlin.math.abs(a - b) <= 120
    }

    override fun locationLabel(locator: String) = runCatching { JSONObject(locator) }.getOrNull()?.let { saved ->
        when {
            saved.has("progression") -> "${(saved.optDouble("progression") * 100).roundToInt()}%"
            saved.has("start") && domText.isNotEmpty() -> "${(saved.optInt("start") * 100.0 / domText.length).roundToInt()}%"
            else -> null
        }
    }

    override fun annotationsChanged() = refreshHighlights()

    override fun railPosition(locator: String) = runCatching { JSONObject(locator) }.getOrNull()?.let { saved ->
        when {
            saved.has("progression") -> (saved.optDouble("progression") * 100).roundToInt()
            saved.has("start") && domText.isNotEmpty() -> (saved.optInt("start") * 100.0 / domText.length).roundToInt()
            else -> null
        }
    }

    override fun openSavedLocator(locator: String) = goTo(locator)

    override fun showReaderMenu() {
        var menuOrigin: String? = currentLocator.takeIf { it.isNotBlank() }
        val hasContents = document?.headings?.isNotEmpty() == true
        showReaderMenuSheet(::searchDialog, location = { dismiss, returnTo, onReturn ->
            // Every jump from one menu opening returns to where the reader opened it.
            val jump = { percent: Int ->
                menuOrigin?.let { origin -> history.addLast(origin); returnLocator = origin; menuOrigin = null }
                jumpToProgress(percent, remember = false)
            }
            ReaderJumpControl(current = (progression * 100).roundToInt(), total = 100, label = "אחוז",
                onPreviewJump = jump, onConfirmedJump = { dismiss(); jump(it) },
                enabled = pageLoaded && domText.isNotEmpty(), min = 0, returnTo = returnTo, onReturn = onReturn)
        }, quick = { readerAppearance() }, tools = {
            readerTools(if (hasContents) ::contentsDialog else null, "מראה הטקסט", ::displaySettings)
        })
    }

    private fun displaySettings() {
        showReaderSheet("מראה הטקסט", "הגדרות משותפות לכל ספרי הטקסט") {
            val settings by repository.settings.collectAsStateWithLifecycle()
            ReadingAppearanceControls(settings, onChange = { next ->
                update { current -> current.mergeReadingAppearanceChange(settings, next) }
            }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), showReadingMode = false)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            bookTools()
        }
    }

    @Composable
    private fun readerAppearance() {
        val s by repository.settings.collectAsStateWithLifecycle()
        org.nina.app.reader.ReaderTextAppearance(FontCatalog.resolve(s.fontFamily).label, s.fontSizeSp.roundToInt(),
            fontFamily = FontCatalog.composeFamily(FontCatalog.resolve(s.fontFamily).id), chooseFont = {
            showReaderChoices("גופן הקריאה", FontCatalog.choices.map { it.label },
                FontCatalog.choices.indexOfFirst { it.id == FontCatalog.resolve(s.fontFamily).id }) { i -> update { it.copy(fontFamily = FontCatalog.choices[i].id) } }
        }, decrease = { update { it.copy(fontSizeSp = (it.fontSizeSp - 2).coerceAtLeast(12f)) } },
            increase = { update { it.copy(fontSizeSp = (it.fontSizeSp + 2).coerceAtMost(60f)) } })
    }

    private fun jumpToProgress(percent: Int, remember: Boolean) {
        if (!pageLoaded || domText.isEmpty()) return
        val start = (percent.coerceIn(0, 100) / 100f * domText.lastIndex).roundToInt()
        goTo(JSONObject().put("start", start).put("end", start + 1).toString(), remember)
    }

    private fun searchDialog() {
        askSearch("חיפוש בספר", offerMarks = false) { query, _ ->
            val matches = HebrewNormalizer.findAll(domText, query).take(200)
            if (matches.isEmpty()) toast("לא נמצאו תוצאות עבור “$query”") else showRtlListDialog(
                if (matches.size >= 200) "200 תוצאות ראשונות" else "${matches.size} תוצאות",
                matches.map { match ->
                    domText.substring((match.start - 24).coerceAtLeast(0), (match.endExclusive + 48).coerceAtMost(domText.length)).replace('\n', ' ')
                }) { selected ->
                    val match = matches[selected]
                    goTo(JSONObject().put("start", match.start).put("end", match.endExclusive).toString())
                }
        }
    }

    private fun contentsDialog() {
        val headings = document?.headings.orEmpty()
        if (headings.isEmpty()) { toast("אין כותרות בקובץ"); return }
        val starts = headings.map { domText.indexOf(it) }
        val here = savedStart(currentLocator) ?: 0
        val current = starts.indexOfLast { it in 0..here }
        showContentsPanel(headings.map { org.nina.app.reader.ReaderContentsEntry(it) }, current) { selected ->
            val start = starts[selected]
            if (start >= 0) goTo(JSONObject().put("start", start).put("end", start + headings[selected].length).toString())
        }
    }

    @Composable
    private fun bookTools() {
        org.nina.app.reader.ReaderAction("כיוון הטקסט בספר הזה", Icons.Outlined.SwapHoriz, {
            showReaderChoices("כיוון הטקסט בספר הזה", listOf("לפי התוכן", "מימין לשמאל", "משמאל לימין"),
                listOf("auto", "rtl", "ltr").indexOf(book?.direction)) { i -> lifecycleScope.launch {
                book?.let { old -> book = old.copy(direction = listOf("auto", "rtl", "ltr")[i]); repository.updateBook(book!!); initialLocator = currentLocator; displayDocument() }
            } }
        }, subtitle = "${when (book?.direction) { "rtl" -> "מימין לשמאל"; "ltr" -> "משמאל לימין"; else -> "לפי התוכן" }} · הספר הנוכחי בלבד")
        if (book?.format == BookFormat.TXT) org.nina.app.reader.ReaderAction("קידוד הטקסט", Icons.Outlined.Code,
            ::encodingDialog, subtitle = "$encoding · הקובץ הנוכחי בלבד")
    }
    private fun update(transform: (ReaderSettings) -> ReaderSettings) { lifecycleScope.launch {
        settingsUpdates.withLock {
            val next = transform(repository.snapshot().settings)
            val anchor = currentLocator
            repository.updateSettings(next)
            initialLocator = anchor
            displayDocument(next)
        }
    } }
    private fun encodingDialog() {
        val encodings = listOf("UTF-8", "windows-1255", "ISO-8859-8", "UTF-16LE", "UTF-16BE")
        showReaderChoices("קידוד הקובץ", encodings, encodings.indexOf(encoding)) { i ->
            encoding = encodings[i]
            lifecycleScope.launch { runCatching { loadDocument() }.onFailure { showError(it) } }
        }
    }

    private val selectionCallback = object : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean { listOf("העתקה", "הדגשה", "הערה", "שיתוף", "פתיחה באפליקציה").forEachIndexed { i, text -> menu.add(0, 8000 + i, i, text) }; return true }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
        override fun onDestroyActionMode(mode: ActionMode) {}
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId !in 8000..8004) return false
            web.evaluateJavascript("JSON.stringify(ninaSelection())") { raw ->
                val selection = runCatching { JSONObject(decodeString(raw)) }.getOrNull() ?: return@evaluateJavascript
                val quote = selection.optString("quote"); if (quote.isBlank()) return@evaluateJavascript
                val locator = JSONObject().put("kind", "text").put("start", selection.optInt("start")).put("end", selection.optInt("end")).toString()
                when (item.itemId) {
                    8000 -> copyText(quote)
                    8001 -> saveAnnotation(AnnotationType.HIGHLIGHT, quote, locator = locator) { refreshHighlights() }
                    8002 -> askText("הערה לטקסט הנבחר") { note -> saveAnnotation(AnnotationType.NOTE, quote, note, locator) { refreshHighlights() } }
                    8003 -> shareText(quote)
                    8004 -> externalTextAction(quote)
                }
                mode.finish()
            }; return true
        }
    }

    private fun refreshHighlights() { lifecycleScope.launch {
        val notes = repository.snapshot().annotations.filter { it.bookId == bookId && !it.deleted && it.type != AnnotationType.BOOKMARK && it.contentVersion == book?.contentVersion }
        web.evaluateJavascript("document.getElementById('marks').innerHTML=''", null)
        notes.forEach { note -> runCatching { JSONObject(note.locator) }.getOrNull()?.let { loc -> if (loc.has("start")) web.evaluateJavascript("ninaMark(${loc.optInt("start")},${loc.optInt("end")})", null) } }
    } }
    private fun decodeString(raw: String): String = runCatching { Json.decodeFromString<String>(raw) }.getOrDefault("")
    override fun onDestroy() { if (::web.isInitialized) { web.stopLoading(); web.destroy() }; super.onDestroy() }

    companion object {
        private val HELPERS = """
            function ninaRange(start,end){var root=document.getElementById('text'),walker=document.createTreeWalker(root,NodeFilter.SHOW_TEXT),n,pos=0,r=document.createRange(),a=false;while(n=walker.nextNode()){var last=pos+n.length;if(!a&&start<=last){r.setStart(n,Math.max(0,start-pos));a=true;}if(a&&end<=last){r.setEnd(n,Math.max(0,end-pos));return r;}pos=last;}return null;}
            function ninaGo(a,b){var r=ninaRange(a,b);if(r){window.ninaRestoredAnchor={start:a,end:a+1};var rect=r.getBoundingClientRect();window.scrollTo(0,window.scrollY+rect.top-24);}}
            function ninaVisibleChapter(){var headings=Array.from(document.querySelectorAll('#text h1,#text h2,#text h3,#text h4,#text h5,#text h6'));var active=headings.filter(function(h){return h.getBoundingClientRect().top<=48;}).pop();return active?active.textContent.trim():'';}
            function ninaVisibleAnchor(){var root=document.getElementById('text'),saved=window.ninaRestoredAnchor;if(saved){var existing=ninaRange(saved.start,saved.end);if(existing){var bounds=existing.getBoundingClientRect();if(bounds.top>=0&&bounds.top<=48)return {start:saved.start,end:saved.end,quote:root.textContent.substring(saved.start,saved.start+64)};}window.ninaRestoredAnchor=null;}var walker=document.createTreeWalker(root,NodeFilter.SHOW_TEXT),node;while(node=walker.nextNode()){if(!node.textContent.trim())continue;var r=document.createRange();r.selectNodeContents(node);var rects=Array.from(r.getClientRects());for(var rect of rects){if(rect.bottom<=24||rect.top>=window.innerHeight||rect.width<=0)continue;var rtl=getComputedStyle(node.parentElement).direction==='rtl',x=rtl?rect.right-1:rect.left+1,y=Math.max(25,rect.top+rect.height/2),caret=document.caretRangeFromPoint(x,y);if(caret&&root.contains(caret.startContainer)){var prefix=document.createRange();prefix.selectNodeContents(root);prefix.setEnd(caret.startContainer,caret.startOffset);var start=prefix.toString().length;return {start:start,end:start+1,quote:root.textContent.substring(start,start+64)};}}}return {};}
            function ninaSelection(){var s=window.getSelection();if(!s.rangeCount)return {};var selected=s.getRangeAt(0),root=document.getElementById('text');if(!root.contains(selected.startContainer)||!root.contains(selected.endContainer))return {};var r=document.createRange();r.selectNodeContents(root);r.setEnd(selected.startContainer,selected.startOffset);var start=r.toString().length;return {quote:selected.toString(),start:start,end:start+selected.toString().length};}
            function ninaMark(a,b){var r=ninaRange(a,b);if(!r)return;Array.from(r.getClientRects()).forEach(function(rect){var d=document.createElement('div');d.style.cssText='left:'+(rect.left+window.scrollX)+'px;top:'+(rect.top+window.scrollY)+'px;width:'+rect.width+'px;height:'+rect.height+'px';document.getElementById('marks').appendChild(d);});}
        """.trimIndent()
    }
}
