# Reading controls verification, 9 October 2026

The library no longer repeats the app title above its heading. Scanning floats over the bottom of the content, filters have a clear selected underline, and long press opens book actions. The shorter bottom navigation retains Material's selected icon indicator. Large text in landscape starts with a list and book sheets respect horizontal system insets.

Reader menus cover at most half the screen. Page entry occupies one row; search and bookmark actions share a row; the library return action remains visible in a fixed footer. Crop adjustment previews the actual page, provides per-edge sliders and presets, and keeps Apply visible while the controls scroll. EPUB and text readers use the same navigation, display and additional-action tabs.

The interaction priorities were informed by [ReadEra's reading and navigation controls](https://readera.org/), [KOReader's user guide](https://koreader.rocks/user_guide/) and [Android's bottom sheet guidance](https://developer.android.com/develop/ui/compose/components/bottom-sheets). UI controls keep native touch targets and named accessibility actions.

## Font and PDF regressions

PDF contrast formerly doubled as EPUB font weight. A native regression reproduced a CSS weight of 800 at contrast 2. The corrected settings preserve regular weight 400 across all six bundled fonts at the same contrast; explicitly selected weight 700 survives subsequent font switches. Old settings payloads default to weight 400. Invalid weights are rejected during backup validation.

The supplied 117-page PDF has no text layer on its first two pages. Native PDFium extracts 438 characters, including 242 Hebrew characters, and glyph rectangles from page three; native search succeeds. A blank-page toast had misleadingly described the cover during normal rendering. It was removed. A synthetic blank-cover fixture verifies that text on later pages remains searchable. The user book is not committed to the repository.

Single taps wait for gesture confirmation, preventing double-tap zoom from also turning a page. Left advances and right returns by default; explicitly saved direction overrides remain supported.

## Checks

- Build, app unit tests and Android lint pass. Lint reports warnings and no errors
- Core: 51 tests; app unit tests: 11 tests; API 35 instrumentation: 34 tests
- API 30: seven focused tests covering reader menus, all bundled fonts, restoration of reading position, filters and contextual book actions
- Full instrumentation includes backup restore, database teardown, the real PDF, selection geometry, zoom gestures and a 1,000-book library
- Library layout checks cover 6-inch portrait, 7-inch landscape and 200 percent text at high density; emulator settings are restored after captures
- Reader menu tests check the half-screen limit, fixed library access, invalid page entry and crop apply/cancel

Repository shutdown waits for observers to finish before closing Room's connection pool. This fixes a reproduced asynchronous teardown crash in the full instrumentation run.

Raw logs and captures are under ignored `artifacts/`. These checks do not certify every BOOX firmware or E Ink refresh mode.
