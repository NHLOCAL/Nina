package org.nina.app.documents

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.nina.core.BookFormat

@RunWith(AndroidJUnit4::class)
class CoverMetadataTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun epub3CoverArtworkAndMetadataAreExtractedWithoutChangingSource() {
        val image = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.DKGRAY) }
        val bytes = ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(); image.recycle()
        val file = File(context.cacheDir, "cover-${UUID.randomUUID()}.epub")
        file.outputStream().use { out -> ZipOutputStream(out).use { zip ->
            fun add(name: String, data: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
            add("META-INF/container.xml", """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>""".toByteArray())
            add("OEBPS/book.opf", """<package xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata><dc:title>כריכה מקורית</dc:title><dc:creator>מחבר בדיקה</dc:creator><dc:language>he</dc:language></metadata><manifest><item id="cover" href="images/cover.png" media-type="image/png" properties="cover-image"/></manifest></package>""".toByteArray())
            add("OEBPS/images/cover.png", bytes)
        } }
        val before = file.readBytes()
        val metadata = Documents.metadata(context, Uri.fromFile(file), file.name, BookFormat.EPUB)
        assertEquals("כריכה מקורית", metadata.title); assertEquals("מחבר בדיקה", metadata.author); assertArrayEquals(bytes, metadata.coverBytes)
        val id = UUID.randomUUID().toString(); assertTrue(CoverStore(context).put(id, metadata.coverBytes!!))
        assertNotNull(BitmapFactory.decodeFile(CoverStore(context).file(id).path)); assertArrayEquals(before, file.readBytes())
    }

    @Test fun staticSvgCoverRendersAndRejectsDocumentEntities() {
        val id = UUID.randomUUID().toString()
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 160"><rect width="120" height="160" fill="white"/><rect x="10" y="10" width="100" height="140" fill="black"/></svg>"""
        assertTrue(CoverStore(context).put(id, svg.toByteArray()))
        val bitmap = BitmapFactory.decodeFile(CoverStore(context).file(id).path)
        assertTrue(bitmap.width <= 480 && bitmap.height <= 640); bitmap.recycle()
        assertThrows(Exception::class.java) { CoverStore(context).put(UUID.randomUUID().toString(), """<!DOCTYPE svg [<!ENTITY leak SYSTEM "file:///etc/passwd">]><svg xmlns="http://www.w3.org/2000/svg">&leak;</svg>""".toByteArray()) }
    }

    @Test fun transparentArtworkIsCompositedOnPaperBeforeJpegStorage() {
        val bitmap = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bitmap).drawRect(20f, 20f, 40f, 60f, android.graphics.Paint().apply { color = android.graphics.Color.BLACK })
        val source = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(); bitmap.recycle()
        val id = UUID.randomUUID().toString(); CoverStore(context).put(id, source)
        val stored = BitmapFactory.decodeFile(CoverStore(context).file(id).path)
        assertTrue(android.graphics.Color.red(stored.getPixel(2, 2)) > 230)
        assertTrue(android.graphics.Color.red(stored.getPixel(30, 40)) < 30); stored.recycle()
    }

    @Test fun pdfFirstPageThumbnailUsesNativeRendererAndRetainsSourceBytes() {
        val fixture = File(context.cacheDir, "metadata-${UUID.randomUUID()}.pdf")
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets.open("hebrew-text.pdf").use { input -> fixture.outputStream().use { input.copyTo(it) } }
        val before = fixture.readBytes()
        val metadata = Documents.metadata(context, Uri.fromFile(fixture), fixture.name, BookFormat.PDF)
        assertTrue(metadata.title.isNotBlank()); assertNotNull(metadata.coverBytes)
        val bitmap = BitmapFactory.decodeByteArray(metadata.coverBytes!!, 0, metadata.coverBytes!!.size)
        assertTrue(bitmap.width <= 320 && bitmap.height <= 600); bitmap.recycle()
        assertArrayEquals(before, fixture.readBytes())
    }
}
