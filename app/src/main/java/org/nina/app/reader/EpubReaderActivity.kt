@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package org.nina.app.reader

import android.app.AlertDialog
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
import android.widget.LinearLayout
import android.widget.CheckBox
import android.widget.EditText
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.FontDownload
import androidx.compose.material.icons.outlined.FormatAlignJustify
import androidx.compose.material.icons.outlined.FormatLineSpacing
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SpaceBar
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material.icons.outlined.TouchApp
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
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.preferences.Color
import org.readium.r2.navigator.preferences.FontFamily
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
        setContentView(container)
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
        return true
    }

    override fun showReaderMenu() {
        showReaderSheet(book?.title ?: "EPUB", navigation = { dismiss ->
            ReaderMenuHeader(dismiss)
            val current by navigator!!.currentLocator.collectAsStateWithLifecycle()
            val positions = menuPositions
            val index = current.locations.position ?: positions.withIndex().minByOrNull { (i, locator) ->
                kotlin.math.abs((locator.locations.totalProgression ?: i.toDouble() / positions.lastIndex.coerceAtLeast(1)) - progression)
            }?.let { it.index + 1 } ?: 1
            ReaderJumpControl(index, positions.size, "מיקום", onPreviewJump = ::jumpToPosition,
                onConfirmedJump = { dismiss(); jumpToPosition(it) }, enabled = positions.isNotEmpty())
            ReaderPrimaryTools(dismiss, ::searchDialog, ::contentsDialog)
        }) { dismiss ->
            readerAppearance(dismiss)
            ReaderSecondaryTools(dismiss, ::displaySettings)
        }
    }

    private fun displaySettings() {
        showReaderSheet("תצוגת הספר") { dismiss -> readerPreferencesTools(dismiss) }
    }

    @Composable
    private fun readerAppearance(dismiss: () -> Unit) {
        val s by repository.settings.collectAsStateWithLifecycle()
        fun resize(delta: Int) { lifecycleScope.launch { preferencesMutex.withLock {
            val current = repository.snapshot().settings
            repository.updateSettings(current.copy(fontSizeSp = (current.fontSizeSp + delta).coerceIn(12f, 60f)))
        } } }
        ReaderTextAppearance(FontCatalog.resolve(s.fontFamily).label, s.fontSizeSp.roundToInt(), chooseFont = {
            dismiss()
            AlertDialog.Builder(this@EpubReaderActivity).setTitle("גופן הקריאה")
                .setItems(FontCatalog.choices.map { it.label }.toTypedArray()) { _, i -> lifecycleScope.launch {
                    preferencesMutex.withLock { repository.updateSettings(repository.snapshot().settings.copy(fontFamily = FontCatalog.choices[i].id)) }
                } }.show()
        }, decrease = { resize(-2) }, increase = { resize(2) },
            enabled = publication?.metadata?.layout != org.readium.r2.shared.publication.Layout.FIXED)
    }

    private fun jumpToPosition(position: Int) {
        val locator = menuPositions.getOrNull(position - 1) ?: return
        activity()
        navigator?.go(locator, animated = false)
    }

    private fun directionDialog() {
        AlertDialog.Builder(this).setTitle("כיוון הספר").setItems(arrayOf("לפי הספר", "מימין לשמאל", "משמאל לימין")) { _, index ->
            lifecycleScope.launch {
                val old = repository.book(bookId) ?: book ?: return@launch
                book = old.copy(direction = listOf("auto", "rtl", "ltr")[index]); repository.updateBook(book!!)
                navigator?.submitPreferences(preferences(repository.settings.value))
            }
        }.show()
    }

    @Composable
    private fun readerPreferencesTools(dismiss: () -> Unit) {
        val s by repository.settings.collectAsStateWithLifecycle()
        val reflowable = publication?.metadata?.layout != org.readium.r2.shared.publication.Layout.FIXED
        fun save(change: (ReaderSettings) -> ReaderSettings) { lifecycleScope.launch { preferencesMutex.withLock { repository.updateSettings(change(repository.snapshot().settings)) } } }
        listOf(
            ReaderTool("גופן", Icons.Outlined.FontDownload, {
                dismiss()
                AlertDialog.Builder(this@EpubReaderActivity).setTitle("גופן הקריאה").setItems(FontCatalog.choices.map { it.label }.toTypedArray()) { _, i -> save { it.copy(fontFamily = FontCatalog.choices[i].id) } }.show()
            }, "גופן", enabled = reflowable),
            ReaderTool("קטן", Icons.Outlined.TextDecrease, { save { it.copy(fontSizeSp = (it.fontSizeSp - 2).coerceAtLeast(12f)) } }, "הקטנת הטקסט", enabled = reflowable && s.fontSizeSp > 12f),
            ReaderTool("גדול", Icons.Outlined.TextIncrease, { save { it.copy(fontSizeSp = (it.fontSizeSp + 2).coerceAtMost(60f)) } }, "הגדלת הטקסט", enabled = reflowable && s.fontSizeSp < 60f),
            ReaderTool("משקל", Icons.Outlined.Contrast, {
                dismiss(); showReaderSlider("משקל הטקסט", s.fontWeight.toFloat(), 300f..700f, steps = 7,
                    format = { FontCatalog.weightLabel(it.roundToInt()) }) { weight -> save { it.copy(fontWeight = weight.roundToInt()) } }
            }, "משקל הטקסט", enabled = reflowable),
            ReaderTool(if (s.continuousScroll) "דפדוף" else "גלילה", Icons.Outlined.SwapVert, { save { it.copy(continuousScroll = !it.continuousScroll) } }, "החלפת גלילה ודפדוף"),
            ReaderTool("שורות", Icons.Outlined.FormatLineSpacing, {
                dismiss(); showReaderSlider("ריווח שורות", s.lineHeight, 1f..3f, steps = 19,
                    format = { String.format(java.util.Locale.ROOT, "%.1f", it) }) { lineHeight -> save { it.copy(lineHeight = lineHeight) } }
            }, "ריווח שורות", enabled = reflowable),
            ReaderTool("שוליים", Icons.Outlined.SpaceBar, {
                dismiss(); showReaderSlider("רוחב השוליים", s.marginsDp.toFloat(), 0f..60f, steps = 29) { margins -> save { it.copy(marginsDp = margins.roundToInt()) } }
            }, "שוליים", enabled = reflowable),
            ReaderTool("יישור", Icons.Outlined.FormatAlignJustify, {
                dismiss(); AlertDialog.Builder(this@EpubReaderActivity).setTitle("יישור הטקסט").setItems(arrayOf("תחילת שורה", "לשני הצדדים", "מרכז")) { _, i -> save { it.copy(alignment = listOf("start", "justify", "center")[i]) } }.show()
            }, "יישור הטקסט", enabled = reflowable),
            ReaderTool("כיוון", Icons.Outlined.SwapHoriz, { dismiss(); directionDialog() }, "כיוון הספר"),
            ReaderTool("כפתורים", Icons.Outlined.TouchApp, { dismiss(); inputSettings() }, "כפתורים ואזורי הקשה")
        ).filterNot { it.label in listOf("גופן", "קטן", "גדול", "כפתורים") }.forEach { tool ->
            ReaderAction(tool.description, tool.icon, tool.onClick, enabled = tool.enabled)
        }
    }

    private fun contentsDialog() {
        fun flatten(links: List<Link>): List<Link> = links.flatMap { listOf(it) + flatten(it.children) }
        val links = flatten(publication?.tableOfContents.orEmpty())
        if (links.isEmpty()) { toast("אין תוכן עניינים בספר"); return }
        showRtlListDialog("תוכן עניינים", links.map { it.title ?: it.href.toString() }) { index ->
            activity(); navigator?.go(links[index], animated = false)
        }
    }

    private fun searchDialog() {
        val field = EditText(this)
        val ignore = CheckBox(this).apply { text = "התעלמות מניקוד וטעמים"; isChecked = true }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(field); addView(ignore) }
        AlertDialog.Builder(this).setTitle("חיפוש בספר").setView(layout).setPositiveButton("חיפוש") { _, _ ->
            val query = field.text.toString().trim()
            if (query.isBlank()) return@setPositiveButton
            lifecycleScope.launch { runCatching {
                val iterator = publication?.search(query, SearchService.Options(diacriticSensitive = !ignore.isChecked, language = "he"))
                    ?: error("אין שירות חיפוש בספר")
                val results = mutableListOf<Locator>()
                try {
                    while (results.size < 500) {
                        val page = iterator.next().getOrElse { error(it.message) } ?: break
                        results += page.locators.take(500 - results.size)
                    }
                } finally { iterator.close() }
                if (results.isEmpty()) toast("לא נמצאו תוצאות") else AlertDialog.Builder(this@EpubReaderActivity)
                    .setTitle("תוצאות חיפוש (עד 500)")
                    .setItems(results.map { listOfNotNull(it.title, it.text.before?.takeLast(35), it.text.highlight, it.text.after?.take(35)).joinToString(" ") }.toTypedArray()) { _, index ->
                        activity(); navigator?.go(results[index], animated = false)
                    }.show()
            }.onFailure { showError(it) } }
        }.setNegativeButton("ביטול", null).show()
    }

    override fun onDestroy() { super.onDestroy(); publication?.close(); publication = null }
}
