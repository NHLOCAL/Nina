package org.nina.app.fonts

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.webkit.WebResourceResponse
import androidx.annotation.FontRes
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.ExperimentalTextApi
import org.nina.app.R

data class ReaderFont(
    val id: String,
    val label: String,
    val category: String,
    @param:FontRes val resourceId: Int,
    val cssFamily: String,
    val filename: String,
    val fontWeightRange: IntRange,
) {
    val assetPath: String get() = "fonts/$filename"
}

/** All choices are real Hebrew/Latin fonts packaged in the APK; no font provider or network. */
@OptIn(ExperimentalTextApi::class)
object FontCatalog {
    const val defaultUiFont = "heebo"
    const val defaultReadingFont = "david-libre"
    val choices: List<ReaderFont> = listOf(
        ReaderFont("david-libre", "דוד ליברה", "serif", R.font.david_libre, "David Libre", "david_libre.ttf", 400..400),
        ReaderFont("frank-ruhl-libre", "פרנק ריהל ליברה", "serif", R.font.frank_ruhl_libre, "Frank Ruhl Libre", "frank_ruhl_libre.ttf", 300..900),
        ReaderFont("noto-serif-hebrew", "נוטו סריף עברי", "serif", R.font.noto_serif_hebrew, "Noto Serif Hebrew", "noto_serif_hebrew.ttf", 100..900),
        ReaderFont("heebo", "היבו", "sans-serif", R.font.heebo, "Heebo", "heebo.ttf", 100..900),
        ReaderFont("assistant", "אסיסטנט", "sans-serif", R.font.assistant, "Assistant", "assistant.ttf", 200..800),
        ReaderFont("noto-sans-hebrew", "נוטו סאנס עברי", "sans-serif", R.font.noto_sans_hebrew, "Noto Sans Hebrew", "noto_sans_hebrew.ttf", 100..900),
    )
    private val aliases = mapOf("serif" to defaultReadingFont, "sans-serif" to defaultUiFont,
        "david libre" to "david-libre", "frank ruhl libre" to "frank-ruhl-libre",
        "noto serif hebrew" to "noto-serif-hebrew", "noto sans hebrew" to "noto-sans-hebrew")
    private val composeFamilies: Map<String, FontFamily> = choices.associate { face ->
        val weights = if (face.fontWeightRange.first == face.fontWeightRange.last) listOf(400) else listOf(300, 400, 500, 600, 700)
        face.id to FontFamily(weights.map { weight ->
            if (face.fontWeightRange.first == face.fontWeightRange.last) Font(face.resourceId, weight = FontWeight(weight))
            else Font(face.resourceId, weight = FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
        })
    }

    fun resolve(id: String): ReaderFont {
        val key = id.trim().lowercase()
        return choices.firstOrNull { it.id == (aliases[key] ?: key) || it.cssFamily.lowercase() == key }
            ?: choices.first { it.id == defaultReadingFont }
    }

    fun composeFamily(id: String): FontFamily = if (id == "monospace") FontFamily.Monospace else composeFamilies.getValue(resolve(id).id)

    fun weightLabel(weight: Int): String = when {
        weight < 400 -> "קל"
        weight == 400 -> "רגיל"
        weight < 600 -> "בינוני"
        else -> "מודגש"
    }

    fun androidTypeface(context: Context, id: String, weight: Int = 400): Typeface {
        if (id == "monospace") return Typeface.MONOSPACE
        val font = resolve(id)
        return requireNotNull(Typeface.Builder(context.assets, font.assetPath).setWeight(weight.coerceIn(font.fontWeightRange))
            .apply { if (font.fontWeightRange.first != font.fontWeightRange.last) setFontVariationSettings("'wght' ${weight.coerceIn(font.fontWeightRange)}") }
            .build()) { "Bundled font is invalid: ${font.id}" }
    }

    fun cssFamilyStack(id: String): String {
        if (id == "monospace") return "monospace"
        val font = resolve(id)
        val fallback = if (font.category == "serif") "Noto Serif Hebrew" else "Noto Sans Hebrew"
        return listOf(font.cssFamily, fallback).distinct().joinToString(",") { "'$it'" } + ",${font.category}"
    }

    fun webFontCss(): String = choices.joinToString("\n") { font ->
        val range = if (font.fontWeightRange.first == font.fontWeightRange.last) "400" else "${font.fontWeightRange.first} ${font.fontWeightRange.last}"
        "@font-face{font-family:'${font.cssFamily}';src:url('https://nina.invalid/${font.assetPath}') format('truetype');font-style:normal;font-weight:$range;font-display:block}"
    }

    /** Only our exact HTTPS font paths are served; all other resources keep the reader's policy. */
    fun webFontResponse(context: Context, uri: Uri): WebResourceResponse? {
        if (uri.scheme != "https" || uri.host != "nina.invalid" || uri.query != null || uri.fragment != null) return null
        val font = choices.firstOrNull { uri.path == "/${it.assetPath}" } ?: return null
        return WebResourceResponse("font/ttf", null, context.assets.open(font.assetPath))
    }
}
