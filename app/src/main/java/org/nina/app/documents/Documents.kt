package org.nina.app.documents

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.*
import java.nio.ByteBuffer
import java.nio.charset.*
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.xmlpull.v1.XmlPullParser
import io.legere.pdfiumandroid.PdfiumCore
import android.graphics.Bitmap
import org.nina.core.BookFormat
import org.w3c.dom.Element

data class DocumentContent(val title: String, val author: String = "", val language: String = "he", val html: String = "", val text: String = "", val warnings: List<String> = emptyList(), val headings: List<String> = emptyList(), val coverBytes: ByteArray? = null)

object Documents {
    const val MAX_TEXT_BYTES = 16 * 1024 * 1024
    const val MAX_ARCHIVE_BYTES = 48 * 1024 * 1024
    fun name(context: Context, uri: Uri): String {
        if (uri.scheme == "file") return File(uri.path ?: "ספר").name
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "ספר"
    }

    fun format(context: Context, uri: Uri, name: String): BookFormat {
        val header = context.contentResolver.openInputStream(uri)?.use { stream ->
            val buffer = ByteArray(8); var length = 0
            while (length < buffer.size) { val read = stream.read(buffer, length, buffer.size - length); if (read < 0) break; length += read }
            buffer.copyOf(length)
        } ?: error("אין גישה לקובץ. יש לבחור אותו מחדש")
        if (header.take(5).toByteArray().contentEquals("%PDF-".toByteArray())) return BookFormat.PDF
        if (header.size >= 4 && header[0] == 0x50.toByte() && header[1] == 0x4b.toByte()) {
            val zip = archive(context, uri)
            if ("word/document.xml" in zip) return BookFormat.DOCX
            if (zip["mimetype"]?.toString(Charsets.UTF_8)?.trim() == "application/epub+zip" || "META-INF/container.xml" in zip) return BookFormat.EPUB
            error("ארכיון זה אינו EPUB או DOCX נתמך")
        }
        if (name.substringAfterLast('.', "").lowercase() == "txt") return BookFormat.TXT
        error("הקובץ אינו EPUB, PDF, TXT או DOCX נתמך")
    }

    fun metadata(context: Context, uri: Uri, name: String, format: BookFormat): DocumentContent = when (format) {
        BookFormat.EPUB -> {
            val zip = archive(context, uri)
            val container = xml(zip["META-INF/container.xml"] ?: error("קובץ EPUB חסר container.xml"))
            val roots = container.getElementsByTagNameNS("*", "rootfile")
            val path = (roots.item(0) as? Element)?.getAttribute("full-path") ?: error("קובץ EPUB חסר תוכן עניינים פנימי")
            val opf = xml(zip[path] ?: error("קובץ EPUB חסר חבילת תוכן"))
            fun field(name: String) = opf.getElementsByTagNameNS("*", name).item(0)?.textContent?.trim().orEmpty()
            val items = opf.getElementsByTagNameNS("*", "item")
            val metas = opf.getElementsByTagNameNS("*", "meta")
            val coverId = (0 until metas.length).map { metas.item(it) as Element }.firstOrNull { it.getAttribute("name") == "cover" }?.getAttribute("content")
            val coverItem = (0 until items.length).map { items.item(it) as Element }.firstOrNull { item ->
                "cover-image" in item.getAttribute("properties").split(' ') || coverId != null && item.getAttribute("id") == coverId
            }
            val cover = coverItem?.let { item -> runCatching {
                val coverPath = zipPath(path.substringBeforeLast('/', ""), item.getAttribute("href"))
                val bytes = zip[coverPath]?.takeIf { it.size <= 4 * 1024 * 1024 } ?: return@runCatching null
                if (coverPath.endsWith(".svg", true)) inlineSvgImages(bytes, coverPath, zip) else bytes
            }.getOrNull() }
            DocumentContent(field("title").ifBlank { name.substringBeforeLast('.') }, field("creator"), field("language").ifBlank { "he" }, coverBytes = cover)
        }
        BookFormat.DOCX -> docx(context, uri, name)
        BookFormat.PDF -> {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: error("אין גישה ל-PDF")
            val pdf = try { PdfiumCore(context).newDocument(descriptor) } catch (failure: Throwable) { descriptor.close(); throw failure }
            pdf.use { document ->
                val metadata = document.getDocumentMeta()
                val image = if (document.getPageCount() > 0) (document.openPage(0) ?: error("עמוד הכריכה אינו זמין")).use { page ->
                    val aspect = page.getPageHeightPoint().toFloat() / page.getPageWidthPoint().coerceAtLeast(1)
                    val height = (320 * aspect).toInt().coerceIn(1, 600)
                    val width = (height / aspect).toInt().coerceIn(1, 320)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try { page.renderPageBitmap(bitmap, 0, 0, width, height, renderAnnot = true); ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray() }
                    finally { bitmap.recycle() }
                } else null
                DocumentContent(metadata.title?.takeIf { it.isNotBlank() && it.lowercase() != "untitled" } ?: name.substringBeforeLast('.'), metadata.author?.takeIf { it.lowercase() != "anonymous" }.orEmpty(), coverBytes = image)
            }
        }
        else -> DocumentContent(name.substringBeforeLast('.'))
    }

    fun txt(context: Context, uri: Uri, encoding: String = "UTF-8"): DocumentContent {
        val data = context.contentResolver.openInputStream(uri)?.use { bounded(it, MAX_TEXT_BYTES) } ?: error("אין גישה לקובץ. יש לבחור אותו מחדש")
        val decoder = Charset.forName(encoding).newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = decoder.decode(ByteBuffer.wrap(data)).toString().removePrefix("\uFEFF")
        return DocumentContent(name(context, uri).substringBeforeLast('.'), html = text.split(Regex("\\n\\s*\\n")).joinToString("") { "<p>${escape(it).replace("\n", "<br>")}</p>" }, text = text)
    }

    fun docx(context: Context, uri: Uri, name: String = name(context, uri)): DocumentContent {
        val zip = archive(context, uri)
        val document = xml(zip["word/document.xml"] ?: error("קובץ DOCX חסר word/document.xml"))
        val paragraphs = document.getElementsByTagNameNS("*", "p")
        val plain = mutableListOf<String>(); val headings = mutableListOf<String>()
        val html = StringBuilder()
        for (i in 0 until paragraphs.length) {
            val p = paragraphs.item(i) as Element
            val style = (p.getElementsByTagNameNS("*", "pStyle").item(0) as? Element)?.let { it.getAttributeNS("http://schemas.openxmlformats.org/wordprocessingml/2006/main", "val").ifBlank { it.getAttribute("w:val") } }.orEmpty()
            val heading = Regex("Heading([1-6])", RegexOption.IGNORE_CASE).find(style)?.groupValues?.get(1)
            val bidi = p.getElementsByTagNameNS("*", "bidi").length > 0
            val tag = if (heading != null) "h$heading" else "p"
            html.append("<$tag${if (bidi) " dir=\"rtl\"" else ""}>")
            val runs = p.getElementsByTagNameNS("*", "r"); val paragraph = StringBuilder()
            if (p.getElementsByTagNameNS("*", "numPr").length > 0) html.append("&#8226; ")
            for (r in 0 until runs.length) {
                val run = runs.item(r) as Element
                val texts = run.getElementsByTagNameNS("*", "t")
                val text = (0 until texts.length).joinToString("") { texts.item(it).textContent }
                paragraph.append(text)
                val bold = run.getElementsByTagNameNS("*", "b").length > 0
                val italic = run.getElementsByTagNameNS("*", "i").length > 0
                html.append(if (bold) "<strong>" else "").append(if (italic) "<em>" else "").append(escape(text)).append(if (italic) "</em>" else "").append(if (bold) "</strong>" else "")
                if (run.getElementsByTagNameNS("*", "br").length > 0) { html.append("<br>"); paragraph.append('\n') }
                if (run.getElementsByTagNameNS("*", "tab").length > 0) { html.append("&#160;&#160;&#160;&#160;"); paragraph.append('\t') }
            }
            html.append("</$tag>"); plain.add(paragraph.toString())
            if (heading != null) headings.add(paragraph.toString())
        }
        val warnings = buildList {
            if (document.getElementsByTagNameNS("*", "tbl").length > 0) add("טבלאות מוצגות כרצף פסקאות")
            if (document.getElementsByTagNameNS("*", "drawing").length > 0 || document.getElementsByTagNameNS("*", "pict").length > 0) add("תמונות ותרשימים אינם מוצגים בגרסה זו")
            if (document.getElementsByTagNameNS("*", "footnoteReference").length > 0) add("הערות שוליים אינן מוצגות בגרסה זו")
        }
        val props = zip["docProps/core.xml"]?.let { xml(it) }
        val title = props?.getElementsByTagNameNS("*", "title")?.item(0)?.textContent?.takeIf { it.isNotBlank() } ?: name.substringBeforeLast('.')
        val author = props?.getElementsByTagNameNS("*", "creator")?.item(0)?.textContent.orEmpty()
        val language = (document.getElementsByTagNameNS("*", "lang").item(0) as? Element)?.getAttributeNS("http://schemas.openxmlformats.org/wordprocessingml/2006/main", "val")?.ifBlank { "he" } ?: "he"
        val cover = zip.entries.firstOrNull { it.key.startsWith("docProps/thumbnail.") }?.value?.takeIf { it.size <= 4 * 1024 * 1024 }
        return DocumentContent(title, author, language = language, html = html.toString(), text = plain.joinToString("\n\n"), warnings = warnings, headings = headings, coverBytes = cover)
    }

    private fun archive(context: Context, uri: Uri): Map<String, ByteArray> {
        var total = 0; var entries = 0
        val result = linkedMapOf<String, ByteArray>()
        context.contentResolver.openInputStream(uri)?.use { stream -> ZipInputStream(BufferedInputStream(stream)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(++entries <= 4096) { "בארכיון יש יותר מדי קבצים" }
                val path = entry.name
                require(!path.startsWith('/') && !path.contains('\\') && path.split('/').none { it == ".." } && !path.contains(':')) { "נתיב לא בטוח בארכיון" }
                if (!entry.isDirectory) {
                    val bytes = bounded(zip, MAX_ARCHIVE_BYTES - total); total += bytes.size
                    require(total <= MAX_ARCHIVE_BYTES) { "תוכן הארכיון גדול מהמגבלה" }
                    require(!result.containsKey(path)) { "בארכיון יש שמות קבצים כפולים" }
                    result[path] = bytes
                }
                zip.closeEntry()
            }
        } } ?: error("אין גישה לקובץ")
        return result
    }

    internal fun xml(bytes: ByteArray): org.w3c.dom.Document {
        // Android's Harmony DOM factory does not implement desktop Xerces features.
        // Tokenize without processing DTDs first, honoring the XML stream encoding.
        val parser = android.util.Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(bytes), null)
        while (true) {
            val event = parser.nextToken()
            require(event != XmlPullParser.DOCDECL) { "מסמכים עם DTD או ישויות חיצוניות אינם נתמכים" }
            if (event == XmlPullParser.END_DOCUMENT) break
        }
        val builder = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true; isExpandEntityReferences = false
        }.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> throw org.xml.sax.SAXException("External XML entities are forbidden") }
        return builder.parse(ByteArrayInputStream(bytes))
    }

    fun bounded(stream: InputStream, limit: Int): ByteArray {
        require(limit >= 0)
        val result = ByteArrayOutputStream(); val buffer = ByteArray(8192)
        while (true) { val n = stream.read(buffer); if (n < 0) break; require(result.size() + n <= limit) { "הקובץ גדול מהמגבלה המותרת" }; result.write(buffer, 0, n) }
        return result.toByteArray()
    }
    fun escape(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private fun zipPath(directory: String, href: String): String {
        val decoded = Uri.decode(href.substringBefore('#').substringBefore('?'))
        require(!decoded.startsWith('/') && ':' !in decoded && '\\' !in decoded)
        val pieces = ArrayDeque<String>()
        (if (directory.isBlank()) decoded else "$directory/$decoded").split('/').forEach { part -> when (part) {
            "", "." -> Unit
            ".." -> { require(pieces.isNotEmpty()); pieces.removeLast() }
            else -> pieces.addLast(part)
        } }
        return pieces.joinToString("/")
    }

    private fun inlineSvgImages(bytes: ByteArray, path: String, archive: Map<String, ByteArray>): ByteArray {
        val svg = xml(bytes)
        val images = svg.getElementsByTagNameNS("*", "image")
        require(images.length <= 32)
        var embeddedBytes = 0
        for (index in 0 until images.length) {
            val element = images.item(index) as Element
            val href = element.getAttributeNS("http://www.w3.org/1999/xlink", "href").ifBlank { element.getAttribute("href") }
            if (href.startsWith("data:")) continue
            val data = archive[zipPath(path.substringBeforeLast('/', ""), href)] ?: continue
            embeddedBytes += data.size; require(embeddedBytes <= 4 * 1024 * 1024)
            val mime = if (href.endsWith(".png", true)) "image/png" else "image/jpeg"
            val embedded = "data:$mime;base64,${android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP)}"
            element.setAttributeNS("http://www.w3.org/1999/xlink", "xlink:href", embedded); element.setAttribute("href", embedded)
        }
        val output = ByteArrayOutputStream()
        javax.xml.transform.TransformerFactory.newInstance().newTransformer().transform(javax.xml.transform.dom.DOMSource(svg), javax.xml.transform.stream.StreamResult(output))
        require(output.size() <= 8 * 1024 * 1024)
        return output.toByteArray()
    }
}
