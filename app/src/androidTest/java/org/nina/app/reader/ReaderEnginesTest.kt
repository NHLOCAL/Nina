@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package org.nina.app.reader

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.core.HebrewNormalizer
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.services.search.SearchService
import org.readium.r2.shared.publication.services.search.search
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser

@RunWith(AndroidJUnit4::class)
class ReaderEnginesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun fixture(name: String): File {
        val file = File(context.cacheDir, "reader-test-$name")
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input -> file.outputStream().use { output -> input.copyTo(output) } }
        return file
    }

    @Test fun nativePdfFindsHebrewAndPreservesSelectionBoxesAcrossZoom() = runBlocking {
        val engine = PdfiumEngine(context)
        val file = fixture("hebrew-text.pdf")
        try {
            engine.open(Uri.fromFile(file).toString())
            assertEquals(2, engine.pageCount)
            val image = engine.render(0, 800, 1f)
            try {
                assertTrue("Native text must preserve mixed Latin", image.text.contains("Nina 123"))
                val hits = engine.search("שלום", ignoreMarks = true)
                assertTrue("Native PDF text: ${image.text}", hits.isNotEmpty())
                assertTrue("Must find second page", hits.any { it.page == 1 })
                val hit = hits.first { it.page == 0 }
                assertTrue(hit.rectangles.isNotEmpty())
                hit.rectangles.forEach { box ->
                    assertTrue("normalized box $box", box.left in 0f..1f && box.top in 0f..1f && box.right in 0f..1f && box.bottom in 0f..1f)
                    assertTrue(box.width() > 0f && box.height() > 0f)
                }
                val selection = engine.selection(hit.page, hit.start, hit.end - 1)
                assertTrue(HebrewNormalizer.findAll(selection.quote, "שלום", ignoreMarks = true).isNotEmpty())
                assertEquals(hit.rectangles, selection.rectangles)
                val enlarged = engine.render(0, 1600, 4f)
                try {
                    assertTrue(enlarged.bitmap.width.toLong() * enlarged.bitmap.height <= PdfiumEngine.MAX_PIXELS)
                    assertTrue(enlarged.bitmap.height <= 4096)
                    assertEquals(image.glyphs, enlarged.glyphs)
                } finally { enlarged.bitmap.recycle() }
            } finally { image.bitmap.recycle() }
        } finally { engine.close(); file.delete() }
    }

    @Test fun blankPdfCoverDoesNotPreventSearchingHebrewOnLaterPages() = runBlocking {
        val engine = PdfiumEngine(context)
        val file = fixture("hebrew-blank-cover.pdf")
        try {
            engine.open(Uri.fromFile(file).toString())
            assertEquals(2, engine.pageCount)
            val cover = engine.render(0, 800, 1f)
            try {
                assertTrue(cover.text.isBlank())
                assertTrue(cover.glyphs.isEmpty())
            } finally { cover.bitmap.recycle() }
            val hits = engine.search("שלום", ignoreMarks = true)
            assertEquals(1, hits.size)
            assertEquals(1, hits.single().page)
            val textPage = engine.render(1, 800, 1f)
            try {
                assertTrue(HebrewNormalizer.findAll(textPage.text, "שלום", true).isNotEmpty())
                assertTrue(textPage.glyphs.isNotEmpty())
            } finally { textPage.bitmap.recycle() }
        } finally { engine.close(); file.delete() }
    }

    @Test fun scannedPdfRendersWithoutInventedTextOrSearchResults() = runBlocking {
        val engine = PdfiumEngine(context)
        val file = fixture("hebrew-scan.pdf")
        try {
            engine.open(Uri.fromFile(file).toString())
            val image = engine.render(0, 1600, 4f)
            try {
                assertTrue(image.text.isBlank())
                assertTrue(image.glyphs.isEmpty())
                assertTrue(engine.search("שלום", true).isEmpty())
                assertTrue(image.bitmap.width.toLong() * image.bitmap.height <= PdfiumEngine.MAX_PIXELS)
            } finally { image.bitmap.recycle() }
        } finally { engine.close(); file.delete() }
    }

    @Test fun malformedPdfProducesAnErrorWithoutKeepingNativeDocumentOpen() = runBlocking {
        val engine = PdfiumEngine(context)
        val file = fixture("malformed.pdf")
        var failed = false
        try { engine.open(Uri.fromFile(file).toString()) } catch (_: Exception) { failed = true }
        finally { engine.close(); file.delete() }
        assertTrue("Malformed PDF must be rejected", failed)
    }

    @Test fun realReadiumOpensRtlEpubAndSearchesHebrewWithOptionalMarks() = runBlocking {
        val file = fixture("hebrew.epub")
        val client = DefaultHttpClient()
        val retriever = AssetRetriever(context.contentResolver, client)
        val asset = retriever.retrieve(file).getOrElse { error(it.message) }
        val publication = PublicationOpener(DefaultPublicationParser(context, client, retriever, pdfFactory = null))
            .open(asset, allowUserInteraction = false).getOrElse { asset.close(); error(it.message) }
        try {
            assertEquals("ספר בדיקה מקורי", publication.metadata.title)
            assertFalse(publication.readingOrder.isEmpty())
            assertFalse(publication.tableOfContents.isEmpty())
            EpubNavigatorFactory(publication).createFragmentFactory(null,
                initialPreferences = EpubPreferences(readingProgression = ReadingProgression.RTL, scroll = false))
            val normalized = publication.search("שלום", SearchService.Options(diacriticSensitive = false, language = "he"))
                ?: error("Readium search service missing")
            val normalizedResults = try { normalized.next().getOrElse { error(it.message) }!!.locators } finally { normalized.close() }
            assertTrue("Search should match plain and marked Hebrew", normalizedResults.size >= 2)
            val exact = publication.search("שלום", SearchService.Options(diacriticSensitive = true, language = "he"))!!
            val exactResults = try { exact.next().getOrElse { error(it.message) }!!.locators } finally { exact.close() }
            assertEquals(1, exactResults.size)
            val latin = publication.search("Nina 123")!!
            val latinResults = try { latin.next().getOrElse { error(it.message) }!!.locators } finally { latin.close() }
            assertTrue(latinResults.isNotEmpty())
            val saved = normalizedResults.first().toJSON()
            assertEquals(normalizedResults.first(), Locator.fromJSON(saved))
        } finally { publication.close(); file.delete() }
    }
}
