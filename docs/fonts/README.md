# Bundled Hebrew fonts

The six font families are copied unchanged from the official Google Fonts repository and included offline as Android font resources and matching WebView/Readium assets. David Libre's existing file is preserved. `sources.json` records each source URL, download date, byte count and SHA-256 fingerprint; each original SIL Open Font License accompanies its family.

Heebo is the interface default. David Libre is the reading default, including the previous `serif` setting. The previous `sans-serif` setting maps to Heebo, and saved `monospace` settings continue to use the platform monospace family. Display-name aliases remain readable.

The five variable fonts declare their actual weight ranges. Compose font declarations select weights 400, 500, 600 and 700; WebView and Readium declare the variable range. David Libre uses its existing regular face. Noto Serif Hebrew and Noto Sans Hebrew provide explicit web-font fallbacks for Hebrew cantillation characters absent from some other families. Mixed Hebrew, vowel marks, Latin and numbers are verified by reader instrumentation.

EPUB fonts are registered using Readium 3.4's font-family declaration API and its authorized local asset server. TXT/DOCX font requests are served only for exact bundled paths at `https://nina.invalid/fonts/`; network loads remain blocked and the CSP permits only same-origin fonts. Fixed-layout EPUB and PDF retain their source glyphs.

Implementation references: [Readium custom EPUB fonts](https://readium.org/kotlin-toolkit/latest/guides/navigator/epub-fonts/), [Android Compose local and variable fonts](https://developer.android.com/develop/ui/compose/text/fonts), and [Google Fonts repository](https://github.com/google/fonts).
