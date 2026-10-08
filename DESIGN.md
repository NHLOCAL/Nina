# Nina visual system

<!-- impeccable:design-schema 1 -->

The built interface is a Hebrew reading folio: dark ink, almost white paper, generous text and thin rules. Its mode is Operate for the library and settings, and Read for the book. Native Material 3 components govern navigation, forms and decisions.

## Typography
Bundled Heebo carries the interface, including the wordmark, headings, labels, controls and native dialogs. Its variable file is registered at explicit regular, medium, semibold and bold weights. The Material type scale uses 24 sp page headings, 20 sp app-bar title text and 17 sp body text with 27 sp line spacing. All roles scale with system text size. Reading content has six separately selectable serif and sans serif families. Font licenses accompany the source.

## Tokens
Ink `#202020`, paper `#fafaf8`, secondary text `#5a5a56`, rules `#b7b7b0`, neutral Material containers including surface variant `#eeeeea` and primary container `#e6e6e0`. State is communicated with text and icons as well as tones. Reading pages use white and black. No gradients, decorative shadows or animation in the reader.

## Layout and interactions
Outer screen margins are 24 dp. Compact layouts use four bottom destinations: library, notebook, statistics and settings. At 720 dp the navigation becomes a rail. Reading uses the complete viewport; a center tap opens labeled actions, and side taps or assigned hardware keys turn pages. Full-screen reading restores from a persisted locator.

The empty library explains the real first action and exposes a labeled import button. Populated libraries offer an artwork grid and a list, with search, status/format filters, shelves and sorting. EPUB/DOCX artwork and PDF first-page thumbnails are shown in grayscale when available. Typography covers are the fallback.

The app bar has a 44 dp minimum content height in portrait and 36 dp in landscape, excluding system insets. Landscape combines brand and screen context into that row, and removes the repeated heading. Safe horizontal insets protect the bar when Android places navigation buttons on the side. Enlarged text and the 48 dp Back action can increase the height.

## Verification
Native screenshots and hierarchy snapshots live in `artifacts/qa` during development. Focused emulator captures checked the removal of decorative secondary copy and the neutral Material palette. A 1,000-book Compose test on the API 30 emulator completed local import in 3,324 ms, displayed the library count after 2,096 ms and displayed a filtered Hebrew-title result after 1,691 ms. These observations do not establish physical device performance. Source truth is `NinaTheme.kt`, `NinaApp.kt`, `DetailScreens.kt` and `UtilityScreens.kt`. Source changes and acceptance evidence take precedence over this design record. Physical E Ink appearance and refresh remain unverified without a BOOX Page.

## Browser statistics report

The standalone reading report uses a separate Material Design inspired layout for the browser: a primary blue active-time card, four compact summary cards, rounded white surfaces and thin blue comparison bars. Bundled Heebo is embedded as a data font, with its original license carried in the document. No remote font or component service is needed.

Daily, weekly, monthly and annual views use keyboard-operable tabs. Complete Hebrew and Latin labels live in wrapping HTML beside the SVG bars; they are not positioned with SVG text anchors. Tables remain available for precise values, and their horizontal scrolling stays within the table container on narrow screens. Additional author/shelf/tag/format breakdowns use disclosure cards. Printing reveals all periods and restores previously collapsed disclosures afterwards.

The design follows [Material cards](https://m3.material.io/components/cards/overview) and uses the [W3C tabs pattern](https://www.w3.org/WAI/ARIA/apg/patterns/tabs/) for semantics and keyboard behavior. The report remains a static snapshot, with the generation time and time zone visible. It contains no annotation text or marketing subtitles.
