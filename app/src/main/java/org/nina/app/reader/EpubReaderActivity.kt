@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package org.nina.app.reader

import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.nina.app.fonts.BooxFontWeightGuard
import android.os.Bundle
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
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SpaceBar
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.nina.core.AnnotationType
import org.nina.core.ReaderSettings
import org.nina.app.fonts.FontCatalog
import org.nina.app.fonts.BundledEpubFonts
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
        lineHeight = settings.lineHeight.toDouble(), pageMargins = settings.marginsDp / 20.0,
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
        showReaderSheet(book?.title ?: "EPUB", "${(progression * 100).roundToInt()}% מהספר",
            footer = { dismiss -> ReaderLibraryFooter(dismiss) }) { dismiss ->
            var tab by remember { mutableIntStateOf(0) }
            TabRow(selectedTabIndex = tab) {
                listOf("ניווט", "תצוגה", "עוד").forEachIndexed { index, label ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(label) })
                }
            }
            when (tab) {
                0 -> {
                    ReaderAction("קפיצה למיקום בספר", Icons.Outlined.MyLocation, { dismiss(); positionDialog() })
                    ReaderAction("תוכן עניינים", Icons.AutoMirrored.Outlined.FormatListBulleted, { dismiss(); contentsDialog() })
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReaderQuickAction("חיפוש", Icons.Outlined.Search, { dismiss(); searchDialog() }, Modifier.weight(1f))
                        ReaderQuickAction("סימנייה", Icons.Outlined.BookmarkBorder, { dismiss(); saveAnnotation(AnnotationType.BOOKMARK) }, Modifier.weight(1f))
                    }
                }
                1 -> readerPreferencesActions(dismiss)
                else -> {
                    ReaderAction("כיוון הספר", Icons.Outlined.SwapHoriz, { dismiss(); directionDialog() })
                    ReaderAction("כפתורים ואזורי הקשה", Icons.Outlined.Keyboard, { dismiss(); inputSettings() })
                    ReaderAction("רענון המסך", Icons.Outlined.Refresh, { dismiss(); if (!eink.fullRefresh()) toast("בוצע רענון Android; רענון חומרת BOOX אינו זמין") })
                }
            }
        }
    }

    private fun positionDialog() {
        lifecycleScope.launch {
            runCatching {
                val positions = publication?.positions().orEmpty()
                if (positions.isEmpty()) { toast("לא ניתן לקפוץ למיקום בספר הזה"); return@runCatching }
                showReaderSlider("קפיצה למיקום בספר", (progression * 100).toFloat(), 0f..100f,
                    format = { "${it.roundToInt()}%" }) { percent ->
                    val target = percent / 100.0
                    val position = positions.withIndex().minByOrNull { (index, locator) ->
                        kotlin.math.abs((locator.locations.totalProgression
                            ?: index.toDouble() / positions.lastIndex.coerceAtLeast(1)) - target)
                    }?.value ?: return@showReaderSlider
                    activity()
                    navigator?.go(position, animated = false)
                }
            }.onFailure { showError(it) }
        }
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
    private fun ColumnScope.readerPreferencesActions(dismiss: () -> Unit) {
        val s by repository.settings.collectAsStateWithLifecycle()
        fun save(next: ReaderSettings) { lifecycleScope.launch { repository.updateSettings(next) } }
        ReaderAction("גופן", Icons.Outlined.FontDownload, {
            dismiss()
            if (publication?.metadata?.layout == org.readium.r2.shared.publication.Layout.FIXED) toast("ב-EPUB עם עימוד קבוע הגופנים נשארים כפי שהם בקובץ המקור")
            else AlertDialog.Builder(this@EpubReaderActivity).setTitle("גופן הקריאה").setItems(FontCatalog.choices.map { it.label }.toTypedArray()) { _, i -> save(s.copy(fontFamily = FontCatalog.choices[i].id)) }.show()
        }, FontCatalog.resolve(s.fontFamily).label)
        ReaderAction("גודל טקסט", Icons.Outlined.TextFields, {
            dismiss(); showReaderSlider("גודל טקסט", s.fontSizeSp, 12f..60f, steps = 47) { save(s.copy(fontSizeSp = it)) }
        }, s.fontSizeSp.roundToInt().toString())
        ReaderAction("ריווח שורות", Icons.Outlined.FormatLineSpacing, {
            dismiss(); showReaderSlider("ריווח שורות", s.lineHeight, 1f..3f, steps = 19,
                format = { String.format(java.util.Locale.ROOT, "%.1f", it) }) { save(s.copy(lineHeight = it)) }
        }, String.format(java.util.Locale.ROOT, "%.1f", s.lineHeight))
        ReaderAction("שוליים", Icons.Outlined.SpaceBar, {
            dismiss(); showReaderSlider("רוחב השוליים", s.marginsDp.toFloat(), 0f..60f, steps = 29) { save(s.copy(marginsDp = it.roundToInt())) }
        }, s.marginsDp.toString())
        ReaderAction("יישור הטקסט", Icons.Outlined.FormatAlignJustify, {
            dismiss(); AlertDialog.Builder(this@EpubReaderActivity).setTitle("יישור הטקסט").setItems(arrayOf("תחילת שורה", "לשני הצדדים", "מרכז")) { _, i -> save(s.copy(alignment = listOf("start", "justify", "center")[i])) }.show()
        })
        ReaderAction("משקל הטקסט", Icons.Outlined.Contrast, {
            dismiss(); showReaderSlider("משקל הטקסט", s.fontWeight.toFloat(), 300f..700f, steps = 7,
                format = { FontCatalog.weightLabel(it.roundToInt()) }) { save(s.copy(fontWeight = it.roundToInt())) }
        }, FontCatalog.weightLabel(s.fontWeight))
        ReaderAction(if (s.continuousScroll) "מעבר לדפדוף" else "מעבר לגלילה", Icons.Outlined.SwapVert, {
            dismiss(); save(s.copy(continuousScroll = !s.continuousScroll))
        }, if (s.continuousScroll) "כעת: גלילה רציפה" else "כעת: דפדוף בעמודים")
    }

    private fun contentsDialog() {
        fun flatten(links: List<Link>): List<Link> = links.flatMap { listOf(it) + flatten(it.children) }
        val links = flatten(publication?.tableOfContents.orEmpty())
        if (links.isEmpty()) { toast("אין תוכן עניינים בספר"); return }
        AlertDialog.Builder(this).setTitle("תוכן עניינים").setItems(links.map { it.title ?: it.href.toString() }.toTypedArray()) { _, index ->
            activity(); navigator?.go(links[index], animated = false)
        }.show()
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
