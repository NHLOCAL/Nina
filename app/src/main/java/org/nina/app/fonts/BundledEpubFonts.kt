@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package org.nina.app.fonts

import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.css.FontStyle
import org.readium.r2.navigator.epub.css.FontWeight
import org.readium.r2.navigator.preferences.FontFamily

/** Readium 3.4 font-face declarations, backed by its authorized local asset server. */
object BundledEpubFonts {
    fun family(id: String): FontFamily = if (id == "monospace") FontFamily.MONOSPACE else FontFamily(FontCatalog.resolve(id).cssFamily)

    fun register(configuration: EpubNavigatorFragment.Configuration, selectedId: String) {
        configuration.servedAssets = configuration.servedAssets + "fonts/.*"
        FontCatalog.choices.forEach { font ->
            val fallback = if (font.category == "serif") FontFamily("Noto Serif Hebrew") else FontFamily("Noto Sans Hebrew")
            configuration.addFontFamilyDeclaration(FontFamily(font.cssFamily),
                alternates = listOf(fallback, if (font.category == "serif") FontFamily.SERIF else FontFamily.SANS_SERIF)
                    .filter { it.name != font.cssFamily }) {
                addFontFace {
                    addSource(font.assetPath, preload = font.id == FontCatalog.resolve(selectedId).id)
                    setFontStyle(FontStyle.NORMAL)
                    if (font.fontWeightRange.first == font.fontWeightRange.last) setFontWeight(FontWeight.NORMAL)
                    else setFontWeight(font.fontWeightRange)
                }
            }
        }
    }
}
