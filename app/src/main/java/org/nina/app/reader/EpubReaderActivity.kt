@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package org.nina.app.reader

import android.content.Context
import android.os.Bundle
import android.os.Build
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.webkit.WebView
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.widget.FrameLayout
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.ViewCarousel
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.nina.core.AnnotationType
import org.nina.core.ReaderSettings
import org.nina.app.fonts.FontCatalog
import org.nina.app.fonts.BundledEpubFonts
import org.nina.app.fonts.BooxFontWeightGuard
import org.nina.app.ui.ReadingAppearanceControls
import org.nina.app.ui.mergeReadingAppearanceChange
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.preferences.Color
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.navigator.preferences.TextAlign
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.search.SearchService
import org.readium.r2.shared.publication.services.search.search
import org.readium.r2.shared.publication.services.positions
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import kotlin.math.roundToInt

class EpubReaderActivity : TrackedReaderActivity() {
    private var publication: Publication? = null
    private var navigator: EpubNavigatorFragment? = null
    private var menuPositions by mutableStateOf<List<Locator>>(emptyList())
    private val preferencesMutex = Mutex()
    private val history = ArrayDeque<Locator>()
    private var returning = false
    private val containerId = 0x4e494e41
    private val selectionCallback = object : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            menu.add(0, 9000, 0, "העתקה")
            menu.add(0, 9001, 0, "הדגשה")
            menu.add(0, 9002, 1, "הערה")
            menu.add(0, 9003, 2, "שיתוף")
            menu.add(0, 9004, 3, "פתיחה באפליקציה")
            return true
        }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
        override fun onDestroyActionMode(mode: ActionMode) {}
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId !in 9000..9004) return false
            lifecycleScope.launch {
                val selected = navigator?.currentSelection() ?: return@launch
                val locator = selected.locator.toJSON().toString()
                val quote = selected.locator.text.highlight.orEmpty()
                activity()
                when (item.itemId) {
                9000 -> copyText(quote)
                9003 -> shareText(quote)
                9004 -> externalTextAction(quote)
                9002 -> askText("הערה") { note ->
                    saveAnnotation(AnnotationType.NOTE, quote, note, locator) { refreshHighlights() }
                }
                else -> saveAnnotation(AnnotationType.HIGHLIGHT, quote, locator = locator) { refreshHighlights() }
                }
                navigator?.clearSelection()
                mode.finish()
            }
            return true
        }
    }

    override fun onCreateView(parent: View?, name: String, context: Context, attrs: AttributeSet): View? {
        if (name in setOf("org.readium.r2.navigator.R2WebView", "org.readium.r2.navigator.R2BasicWebView") &&
            Build.MANUFACTURER.equals("ONYX", ignoreCase = true) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            // createView constructs the original XML class directly without invoking inflater factories again.
            val inflater = LayoutInflater.from(context)
            val web = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) inflater.createView(context, name, null, attrs)
                else inflater.createView(name, null, attrs)) as WebView
            WebViewCompat.addDocumentStartJavaScript(web,
                BooxFontWeightGuard.documentStartScript(intent.getBooleanExtra("auditFontFrames", false)),
                setOf("https://readium_package"))
            if (intent.getBooleanExtra("auditFontFrames", false)) android.util.Log.i("NinaExternalFontProbe", "document-start registered for $name")
            return web
        }
        return super.onCreateView(parent, name, context, attrs)
    }

    override suspend fun openReader(uri: String) {
        val container = FrameLayout(this).apply { id = containerId; setBackgroundColor(android.graphics.Color.WHITE) }
        setReaderContent(container)
        val http = DefaultHttpClient()
        val retriever = AssetRetriever(contentResolver, http)
        val asset = retriever.retrieve(AbsoluteUrl(uri) ?: error("כתובת קובץ לא תקינה"))
            .getOrElse { error("לא ניתן לגשת ל-EPUB: ${it.message}") }
        val pub = PublicationOpener(DefaultPublicationParser(this, httpClient = http, assetRetriever = retriever, pdfFactory = null))
            .open(asset, allowUserInteraction = false, onCreatePublication = {
                if (Build.MANUFACTURER.equals("ONYX", ignoreCase = true) &&
                    !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) BooxFontWeightGuard.preparePublication(this,
                    auditFrames = this@EpubReaderActivity.intent.getBooleanExtra("auditFontFrames", false))
            }).getOrElse { asset.close(); error("לא ניתן לפתוח EPUB: ${it.message}") }
        publication = pub
        lifecycleScope.launch { runCatching { pub.positions() }.onSuccess { menuPositions = it }.onFailure { showError(it) } }
        val factory = EpubNavigatorFactory(pub)
        supportFragmentManager.fragmentFactory = factory.createFragmentFactory(
            initialLocator = decodeLocator(initialLocator),
            initialPreferences = preferences(repository.settings.value),
            configuration = EpubNavigatorFragment.Configuration {
                selectionActionModeCallback = selectionCallback
                BundledEpubFonts.register(this, repository.settings.value.fontFamily)
            },
            listener = object : EpubNavigatorFragment.Listener {
                override fun onExternalLinkActivated(url: AbsoluteUrl) {
                    activity(); persistCheckpoint()
                    runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url.toString()))) }
                        .onFailure { showError(it) }
                }
                override fun onJumpToLocator(locator: Locator) {
                    if (!returning) navigator?.currentLocator?.value?.let { old -> if (old != locator) history.addLast(old) }
                    returnLocator = history.lastOrNull()?.toJSON()?.toString()
                }
            }
        )
        supportFragmentManager.beginTransaction()
            .add(containerId, EpubNavigatorFragment::class.java, Bundle(), "epub")
            .commitNow()
        val nav = supportFragmentManager.findFragmentByTag("epub") as EpubNavigatorFragment
        navigator = nav
        nav.addInputListener(object : InputListener {
            override fun onTap(event: TapEvent): Boolean { tapAt(event.point.x, nav.view?.width ?: 1); return true }
            override fun onDrag(event: org.readium.r2.navigator.input.DragEvent): Boolean { activity(); return false }
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { nav.currentLocator.collect { locator ->
                    locationChanged(locator.toJSON().toString(), locator.locations.totalProgression ?: locator.locations.progression ?: 0.0)
                    fun chapter(links: List<Link>): String? = links.firstNotNullOfOrNull { link ->
                        if (link.href.toString().substringBefore('#') == locator.href.toString().substringBefore('#')) link.title
                        else chapter(link.children)
                    }
                    updateReadingStatus(chapter = locator.title?.takeIf { it.isNotBlank() } ?: chapter(publication?.tableOfContents.orEmpty()))
                } }
                launch { repository.settings.collect { nav.submitPreferences(preferences(it)) } }
            }
        }
        refreshHighlights()
    }

    private fun preferences(settings: ReaderSettings) = EpubPreferences(
        fontFamily = BundledEpubFonts.family(settings.fontFamily), fontSize = settings.fontSizeSp / 16.0,
        lineHeight = settings.lineHeight.toDouble(), paragraphSpacing = 1.0, pageMargins = settings.marginsDp / 20.0,
        textAlign = when (settings.alignment) { "justify" -> TextAlign.JUSTIFY; "center" -> TextAlign.CENTER; else -> TextAlign.START },
        scroll = settings.continuousScroll, publisherStyles = false,
        readingProgression = when (book?.direction) { "rtl" -> ReadingProgression.RTL; "ltr" -> ReadingProgression.LTR; else -> null },
        textColor = Color(android.graphics.Color.BLACK), backgroundColor = Color(android.graphics.Color.WHITE),
        fontWeight = settings.fontWeight.coerceIn(100, 900) / 400.0
    )

    private fun decodeLocator(raw: String?) = raw?.let { runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull() }

    private fun refreshHighlights() { lifecycleScope.launch {
        val annotations = repository.snapshot().annotations.filter { it.bookId == bookId && !it.deleted && it.contentVersion == book?.contentVersion && it.type != AnnotationType.BOOKMARK }
        navigator?.applyDecorations(annotations.mapNotNull { note -> decodeLocator(note.locator)?.let {
            Decoration(note.id, it, Decoration.Style.Highlight(android.graphics.Color.argb(70, 80, 80, 80)))
        } }, "annotations")
    } }

    override fun turnPage(forward: Boolean) {
        val changed = if (forward) navigator?.goForward(animated = false) else navigator?.goBackward(animated = false)
        if (changed == true) eink.pageTurn(repository.settings.value.refreshEveryPages)
    }

    override fun returnFromNavigation(): Boolean {
        val old = history.removeLastOrNull() ?: return false
        returning = true
        navigator?.go(old, animated = false)
        returning = false
        returnLocator = history.lastOrNull()?.toJSON()?.toString()
        return true
    }

    override fun sameLocation(saved: String, current: String): Boolean {
        val a = decodeLocator(saved) ?: return false
        val b = decodeLocator(current) ?: return false
        a.locations.position?.let { position -> b.locations.position?.let { return it == position } }
        val first = a.locations.totalProgression ?: return false
        val second = b.locations.totalProgression ?: return false
        return a.href == b.href && kotlin.math.abs(first - second) < .002
    }

    override fun locationLabel(locator: String): String? = decodeLocator(locator)?.let { saved ->
        saved.locations.totalProgression?.let { "${(it * 100).roundToInt()}%" } ?: saved.title
    }

    override fun annotationsChanged() = refreshHighlights()

    override fun railPosition(locator: String): Int? = decodeLocator(locator)?.let { saved ->
        saved.locations.position ?: saved.locations.totalProgression?.let { progress ->
            menuPositions.withIndex().minByOrNull { (_, candidate) ->
                kotlin.math.abs((candidate.locations.totalProgression ?: 0.0) - progress)
            }?.index?.plus(1)
        }
    }

    override fun openSavedLocator(locator: String) {
        decodeLocator(locator)?.let { activity(); navigator?.go(it, animated = false) }
    }

    override fun showReaderMenu() {
        var menuOrigin: Locator? = navigator?.currentLocator?.value
        val hasContents = publication?.tableOfContents?.isNotEmpty() == true
        showReaderMenuSheet(::searchDialog, location = { dismiss, returnTo, onReturn ->
            val current by navigator!!.currentLocator.collectAsStateWithLifecycle()
            val positions = menuPositions
            val index = current.locations.position ?: positions.withIndex().minByOrNull { (i, locator) ->
                kotlin.math.abs((locator.locations.totalProgression ?: i.toDouble() / positions.lastIndex.coerceAtLeast(1)) - progression)
            }?.let { it.index + 1 } ?: 1
            // Every jump from one menu opening returns to where the reader opened it.
            val jump = { target: Int ->
                menuOrigin?.let { origin -> history.addLast(origin); returnLocator = origin.toJSON().toString(); menuOrigin = null }
                jumpToPosition(target)
            }
            ReaderJumpControl(index, positions.size, "מיקום", onPreviewJump = jump,
                onConfirmedJump = { dismiss(); jump(it) }, enabled = positions.isNotEmpty(), returnTo = returnTo, onReturn = onReturn)
        }, quick = { readerAppearance() }, tools = {
            readerTools(if (hasContents) ::contentsDialog else null, "מראה הטקסט", ::displaySettings)
        })
    }

    private fun displaySettings() {
        showReaderSheet("מראה הטקסט", "הגדרות משותפות לכל ספרי הטקסט") {
            readerPreferencesTools()
        }
    }

    @Composable
    private fun readerAppearance() {
        val s by repository.settings.collectAsStateWithLifecycle()
        fun resize(delta: Int) { lifecycleScope.launch { preferencesMutex.withLock {
            val current = repository.snapshot().settings
            val nextSize = if (delta < 0) (current.fontSizeSp + delta).coerceAtLeast(12f)
                else (current.fontSizeSp + delta).coerceAtMost(60f)
            repository.updateSettings(current.copy(fontSizeSp = nextSize))
        } } }
        ReaderTextAppearance(FontCatalog.resolve(s.fontFamily).label, s.fontSizeSp.roundToInt(),
            fontFamily = FontCatalog.composeFamily(FontCatalog.resolve(s.fontFamily).id), chooseFont = {
            showReaderChoices("גופן הקריאה", FontCatalog.choices.map { it.label },
                FontCatalog.choices.indexOfFirst { it.id == FontCatalog.resolve(s.fontFamily).id }) { i -> lifecycleScope.launch {
                preferencesMutex.withLock { repository.updateSettings(repository.snapshot().settings.copy(fontFamily = FontCatalog.choices[i].id)) }
            } }
        }, decrease = { resize(-2) }, increase = { resize(2) },
            enabled = publication?.metadata?.layout != org.readium.r2.shared.publication.Layout.FIXED)
    }

    private fun jumpToPosition(position: Int) {
        val locator = menuPositions.getOrNull(position - 1) ?: return
        activity()
        // The menu records its own single return point.
        returning = true
        navigator?.go(locator, animated = false)
        returning = false
    }

    private fun directionDialog() {
        showReaderChoices("כיוון הטקסט בספר הזה", listOf("לפי הספר", "מימין לשמאל", "משמאל לימין"),
            listOf("auto", "rtl", "ltr").indexOf(book?.direction)) { index ->
            lifecycleScope.launch {
                val old = repository.book(bookId) ?: book ?: return@launch
                book = old.copy(direction = listOf("auto", "rtl", "ltr")[index]); repository.updateBook(book!!)
                navigator?.submitPreferences(preferences(repository.settings.value))
            }
        }
    }

    @Composable
    private fun readerPreferencesTools() {
        val s by repository.settings.collectAsStateWithLifecycle()
        val reflowable = publication?.metadata?.layout != org.readium.r2.shared.publication.Layout.FIXED
        fun save(change: (ReaderSettings) -> ReaderSettings) { lifecycleScope.launch { preferencesMutex.withLock { repository.updateSettings(change(repository.snapshot().settings)) } } }
        if (reflowable) {
            ReadingAppearanceControls(s, onChange = { next -> save { current -> current.mergeReadingAppearanceChange(s, next) } },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        } else {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("העימוד המקורי של הספר נשמר", style = MaterialTheme.typography.titleMedium)
                Text("לספר הזה יש פריסה קבועה, ולכן אי אפשר לשנות את הגופן ואת מרווחי הטקסט",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ReaderToolRows(listOf(
                ReaderTool("דפדוף", Icons.Outlined.ViewCarousel, { save { it.copy(continuousScroll = false) } }, active = !s.continuousScroll),
                ReaderTool("גלילה", Icons.Outlined.SwapVert, { save { it.copy(continuousScroll = true) } }, active = s.continuousScroll)
            ))
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        ReaderAction("כיוון הטקסט בספר הזה", Icons.Outlined.SwapHoriz, ::directionDialog,
            subtitle = "${when (book?.direction) { "rtl" -> "מימין לשמאל"; "ltr" -> "משמאל לימין"; else -> "לפי הספר" }} · הספר הנוכחי בלבד")
    }

    private fun contentsDialog() {
        fun flatten(links: List<Link>, depth: Int): List<Pair<Link, Int>> =
            links.flatMap { listOf(it to depth) + flatten(it.children, depth + 1) }
        val links = flatten(publication?.tableOfContents.orEmpty(), 0)
        if (links.isEmpty()) { toast("אין תוכן עניינים בספר"); return }
        val here = navigator?.currentLocator?.value
        val resource = here?.href?.toString()?.substringBefore('#')
        val current = links.indexOfLast { (link, _) -> link.title != null && link.title == readingContext }
            .takeIf { it >= 0 } ?: links.indexOfFirst { (link, _) -> link.href.toString().substringBefore('#') == resource }
        showContentsPanel(links.map { (link, depth) -> ReaderContentsEntry(link.title ?: link.href.toString(), depth) }, current) { index ->
            navigator?.go(links[index].first, animated = false)
        }
    }

    private fun searchDialog() {
        askSearch("חיפוש בספר", offerMarks = true) { query, ignoreMarks ->
            lifecycleScope.launch { runCatching {
                val iterator = publication?.search(query, SearchService.Options(diacriticSensitive = !ignoreMarks, language = "he"))
                    ?: error("אין שירות חיפוש בספר")
                val results = mutableListOf<Locator>()
                try {
                    while (results.size < 500) {
                        val page = iterator.next().getOrElse { error(it.message) } ?: break
                        results += page.locators.take(500 - results.size)
                    }
                } finally { iterator.close() }
                if (results.isEmpty()) toast("לא נמצאו תוצאות עבור “$query”") else showRtlListDialog(
                    if (results.size >= 500) "500 תוצאות ראשונות" else "${results.size} תוצאות",
                    results.map { listOfNotNull(it.title, it.text.before?.takeLast(35), it.text.highlight, it.text.after?.take(35)).joinToString(" ") }) { index ->
                        activity(); navigator?.go(results[index], animated = false)
                    }
            }.onFailure { showError(it) } }
        }
    }

    override fun onDestroy() { super.onDestroy(); publication?.close(); publication = null }
}
