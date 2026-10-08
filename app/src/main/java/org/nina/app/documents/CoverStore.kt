package org.nina.app.documents

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import com.caverock.androidsvg.SVG
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID

/** Bounded, replaceable metadata artwork. Original book files are never modified. */
class CoverStore(context: Context) {
    private val directory = File(context.filesDir, "covers").apply { check(mkdirs() || isDirectory) }
    fun file(bookId: String): File { UUID.fromString(bookId); return File(directory, "$bookId.jpg") }

    fun put(bookId: String, bytes: ByteArray): Boolean {
        require(bytes.size <= 8 * 1024 * 1024)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val bitmap = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            require(bounds.outWidth <= 20_000 && bounds.outHeight <= 20_000 && bounds.outWidth.toLong() * bounds.outHeight <= 100_000_000)
            val sampling = BitmapFactory.Options().apply { inSampleSize = 1; while (bounds.outWidth / inSampleSize > 480 || bounds.outHeight / inSampleSize > 640) inSampleSize *= 2 }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sampling) ?: return false
        } else {
            // A preflight XML pass rejects all DTDs before the static SVG renderer sees it.
            val document = Documents.xml(bytes)
            if (document.documentElement.localName != "svg") return false
            val images = document.getElementsByTagNameNS("*", "image")
            require(images.length <= 32)
            for (index in images.length - 1 downTo 0) {
                val image = images.item(index) as org.w3c.dom.Element
                val href = image.getAttributeNS("http://www.w3.org/1999/xlink", "href").ifBlank { image.getAttribute("href") }
                if (!href.startsWith("data:image/") || !href.substringBefore(',').endsWith(";base64")) { image.parentNode.removeChild(image); continue }
                val encoded = href.substringAfter(','); require(encoded.length <= 6 * 1024 * 1024)
                val raster = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(raster, 0, raster.size, info)
                require(info.outWidth in 1..20_000 && info.outHeight in 1..20_000 && info.outWidth.toLong() * info.outHeight <= 100_000_000)
                val sample = BitmapFactory.Options().apply { inSampleSize = 1; while (info.outWidth / inSampleSize > 480 || info.outHeight / inSampleSize > 640) inSampleSize *= 2 }
                val decoded = BitmapFactory.decodeByteArray(raster, 0, raster.size, sample) ?: error("הכריכה מכילה תמונה שאינה תקינה")
                val small = java.io.ByteArrayOutputStream()
                try { decoded.compress(Bitmap.CompressFormat.PNG, 100, small) } finally { decoded.recycle() }
                val safe = "data:image/png;base64,${android.util.Base64.encodeToString(small.toByteArray(), android.util.Base64.NO_WRAP)}"
                image.setAttributeNS("http://www.w3.org/1999/xlink", "xlink:href", safe); image.setAttribute("href", safe)
            }
            val safeSvg = java.io.ByteArrayOutputStream()
            javax.xml.transform.TransformerFactory.newInstance().newTransformer().transform(javax.xml.transform.dom.DOMSource(document), javax.xml.transform.stream.StreamResult(safeSvg))
            val svg = SVG.getFromInputStream(ByteArrayInputStream(safeSvg.toByteArray()))
            val ratio = svg.documentAspectRatio.takeIf { it.isFinite() && it > 0 } ?: .75f
            val height = (320 / ratio).toInt().coerceIn(1, 640)
            Bitmap.createBitmap((height * ratio).toInt().coerceIn(1, 480), height, Bitmap.Config.ARGB_8888).apply {
                val canvas = Canvas(this); canvas.drawColor(android.graphics.Color.WHITE); svg.renderToCanvas(canvas)
            }
        }
        val target = file(bookId)
        val temporary = File(directory, ".${UUID.randomUUID()}.tmp")
        val encodedImage = if (bitmap.hasAlpha()) Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).apply {
            val canvas = Canvas(this); canvas.drawColor(android.graphics.Color.WHITE); canvas.drawBitmap(bitmap, 0f, 0f, null)
        } else bitmap
        try {
            temporary.outputStream().use { out -> check(encodedImage.compress(Bitmap.CompressFormat.JPEG, 90, out)); out.fd.sync() }
            require(temporary.length() <= 4 * 1024 * 1024)
            var used = directory.listFiles().orEmpty().filter { it.extension == "jpg" && it != target }.sumOf { it.length() }
            directory.listFiles().orEmpty().filter { it.extension == "jpg" && it != target }.sortedBy { it.lastModified() }.forEach { old ->
                if (used + temporary.length() > 64L * 1024 * 1024) { val length = old.length(); if (old.delete()) used -= length }
            }
            check(temporary.renameTo(target)); return true
        } finally { if (encodedImage !== bitmap) encodedImage.recycle(); bitmap.recycle(); temporary.delete() }
    }
}
