# Reading controls verification, 9 October 2026

The library no longer repeats the app title above its heading. Scanning floats over the bottom of the content, filters have a clear selected underline, and long press opens book actions. The shorter bottom navigation uses Material's selected icon indicator with a dark background and white selected icon. Covers, lists and source folders are directly selectable. Folder navigation preserves search, filters, book actions, breadcrumbs and Android Back behavior.

Reader menus cover at most half the screen and are capped at 340 dp in portrait. PDF, EPUB and text readers share the same hierarchy: library and close, immediate location entry and slider, contents/search/bookmark, then reading appearance and secondary tools. EPUB uses the publication's stable positions, PDF uses physical page numbers, and text uses percentage. No navigation tabs or extra dialog are needed to jump. The location field keeps numeric order inside the RTL interface. The slider has a 24 dp round thumb, a 48 dp touch area and 24 dp outer margins. Font selection and size are directly accessible; PDF exposes crop and page/width fit instead. Unsupported PDF contents is disabled.

In short landscape windows, library and close join the primary icon row. All navigation remains pinned, while secondary tools are reachable with a short content scroll. Numeric entry and Go remain above the keyboard. Crop adjustment previews the actual page, provides per-edge sliders and presets, and keeps Apply visible while the controls scroll. Contents rows align right before the dialog's first paint and after recycling, preserving English title order. EPUB paragraph spacing is 1 rem; text paragraphs use 1.25 em and headings have larger section gaps.

The interaction priorities were informed by [ReadEra's reading and navigation controls](https://readera.org/), [KOReader's user guide](https://koreader.rocks/user_guide/) and [Android's bottom sheet guidance](https://developer.android.com/develop/ui/compose/components/bottom-sheets). UI controls keep native touch targets and named accessibility actions.

## Font and PDF regressions

PDF contrast formerly doubled as EPUB font weight. A native regression reproduced a CSS weight of 800 at contrast 2. The corrected settings preserve regular weight 400 across all six bundled fonts at the same contrast; explicitly selected weight 700 survives subsequent font switches. Old settings payloads default to weight 400. Invalid weights are rejected during backup validation.

On the attached BOOX, an anonymous manufacturer stylesheet additionally forced four groups of selectors to weight 900 with `!important`. The guard removes only those four weight declarations after matching their complete signature, retaining publisher emphasis and other styles. [Android's document-start API](https://developer.android.com/reference/androidx/webkit/WebViewCompat#addDocumentStartJavaScript(android.webkit.WebView,java.lang.String,java.util.Set%3Cjava.lang.String%3E)) registers it before Readium loads its WebView. Older EPUB WebViews use runtime HTML injection; archive bytes remain unchanged. Encoding preservation and repeated stylesheet injection are covered by regression tests. After unlocking the physical BOOX, the supplied EPUB passed the six-font test: all sampled regular paragraphs stayed at 400 and semantic emphasis stayed at 700. Forty-five sampled frames during initial rendering and font changes contained no heavier paragraph. Registration of the document-start guard was confirmed. The emulator also verifies initial frames with publisher content scripts blocked by CSP.

The supplied 117-page PDF has no text layer on its first two pages. Native PDFium extracts 438 characters, including 242 Hebrew characters, and glyph rectangles from page three; native search succeeds. A blank-page toast had misleadingly described the cover during normal rendering. It was removed. A synthetic blank-cover fixture verifies that text on later pages remains searchable. The user book is not committed to the repository.

Single PDF taps wait for gesture confirmation, preventing double-tap zoom from also turning a page. Left advances and right returns by default; explicitly saved direction overrides remain supported. The attached device retained the older global setting `turnRightAdvances=true`; it was explicitly changed to false through Settings as requested. A read-only database comparison confirms every other reader preference is unchanged. Android can consume the first arrow key down when leaving touch mode, so an unmatched key up also activates the configured action without doubling normal down/up pairs. Text readers now save their DOM anchor after the scroll completes, avoiding a moved page with a stale saved position.

## Checks

- Build, app unit tests and Android lint pass. Lint reports warnings and no errors
- Core: 57 tests; app unit tests: 13 tests; API 35: all 45 tests in the full suite plus one additional initial-render regression (116 distinct tests total)
- API 30: five focused tests verify 42 native and saved-location transitions across three formats, including exact single-page PDF key movement, plus initial and recycled RTL contents rows; the four library interaction tests also passed
- Full instrumentation includes backup restore, database teardown, the real PDF, selection geometry, zoom gestures and a 1,000-book library
- Library layout checks cover 6-inch portrait, 7-inch landscape and 200 percent text at high density; emulator settings are restored after captures
- Reader menu tests check both supplied EPUB/PDF files, slider endpoints, direct numeric navigation, the half-screen limit, library access, invalid entry and crop apply/cancel
- Native menu captures verify both actual formats, numeric keyboards, landscape at 160 percent text, 24 dp side margins and secondary targets of at least 48 dp; emulator settings and test fixtures are restored
- Physical BOOX: the real EPUB six-font/first-frame test and all three native input tests pass; the latter verify 42 transitions with global and per-book direction settings. The requested RTL default and every other original reader preference remain intact after testing. The installed APK hash matches the delivered APK

Repository shutdown waits for observers to finish before closing Room's connection pool. This fixes a reproduced asynchronous teardown crash in the full instrumentation run.

Raw logs and captures are under ignored `artifacts/`. These checks do not certify every BOOX firmware or E Ink refresh mode.
