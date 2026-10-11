# Compact native UI verification

Recorded 11 October 2026 (Asia/Jerusalem). This section records the first compact revision on an Android API 30 emulator, before the rectangular slider handles and full-page crop editor. Earlier results under `artifacts/qa/ui-redesign` belong to the superseded spacious iteration and are not compact acceptance results.

Debug APK SHA-256: `7202F9B6B528DFFAB7B903AD6A4AA30769EF056A0F7117A28B8B955280BFBD6A`

## Build and automated checks

| Check | Observed result | Evidence |
| --- | --- | --- |
| Final build | Successful in 2m 30s | `artifacts/qa/ui-compact/build-final.log` |
| Android lint | Zero errors, 80 warnings | `app/build/reports/lint-results-debug.html` |
| Core unit tests | 57 passed; zero failures, errors or skips | `core/build/test-results/test` |
| App unit tests | 18 passed; zero failures, errors or skips | `app/build/test-results/testDebugUnitTest` |
| UI instrumentation | 33 passed in 73.008 seconds | `artifacts/qa/ui-compact/ui-tests.log` |
| Reader instrumentation | Runner reports OK for 24 cases in 75.092 seconds; 21 executed passes and three fixture-dependent assumptions | `artifacts/qa/ui-compact/reader-tests.log` |

The reader suite's two external-file navigation tests in `ReaderMenuTest` and one external-publication font test in `ReaderFontsTest` require arguments not supplied to this run. Their assumptions do not establish external EPUB/PDF coverage. Repository fixture tests and capture flows are reported separately below.

## Completed capture runs

| Simulated layout | Captures | Result and evidence |
| --- | --- | --- |
| Seven-inch portrait, 1264 x 1680 pixels, density override 300, font scale 1.0, TXT | 17 PNG/XML pairs | Zero harness failures; original emulator settings restored exactly. `artifacts/qa/ui-compact/sizes-text-final/results.json` |
| Six-inch portrait, 1072 x 1448 pixels, density override 300, font scale 1.0, PDF | 19 PNG/XML pairs | Zero harness failures; original emulator settings restored exactly. `artifacts/qa/ui-compact/sizes-pdf/results.json` |
| 7.8-inch portrait, 1404 x 1872 pixels, density override 300, font scale 1.0, EPUB | 17 PNG/XML pairs | This scenario passed in `artifacts/qa/ui-compact/sizes-epub/results.json`; the same run's landscape failure is described below |
| Seven-inch landscape, 1680 x 1264 pixels, density override 480, font scale 2.0, EPUB | 17 PNG/XML pairs | Corrected harness rerun passed, with exact settings restoration. `artifacts/qa/ui-compact/sizes-epub-scroll-fix/results.json` |

These four scenarios account for 70 passing captures. Each run records the APK hash above. Adjacent PNG/XML files retain the captured visual and accessibility evidence.

Two earlier compact harness runs failed in `sizes-baseline` and `sizes-text`. Compose exposed the location description on a child rather than the clickable row, then exposed the number description beneath its EditText ancestor. The harness now resolves those actual ancestors before checking/tapping. The final TXT run completed cleanly. The failed run logs remain evidence of those harness errors, not passing captures.

The first extreme EPUB run failed to expand the font list because a partially clipped row's center landed exactly on its scroll viewport boundary. The harness now intersects each target with its observed scroll ancestors before tapping. The isolated rerun passed all 17 captures without a product-code change. This does not relabel the original failed run as passing.

## Rectangular slider follow-up

Commit `2b4a10e` changes the shared slider to a 4 dp flat rail and a 14 x 22 dp rectangular handle. Its debug build succeeded in 36 seconds (`artifacts/qa/ui-final/slider-build.log`), APK SHA-256 `F0455DA4B79851E3662AA52E0A9100BDD905154732F032DF3EAD88657A1E2F83`.

All 12 reader-control and input-settings instrumentation cases passed in 16.12 seconds (`artifacts/qa/ui-final/slider-tests.log`). The focused seven-inch TXT capture passed 11 PNG/XML checks and restored emulator settings exactly (`artifacts/qa/ui-final/slider-text/results.json`). The new rectangular handle and stronger rail were visually inspected in the real reading menu.

## Full-page crop follow-up

The current debug APK has SHA-256 `A1F3D06CB4C9C6AD372DD351F6AC777429933932313FAE02403C1BEA463D73DB`. It replaces the miniature crop sheet with direct editing of the reading page. The RTL toolbar places Apply at the left, Cancel beside it and tools at the right.

The initial full build passed in 50 seconds; the final build after review and gesture corrections passed in 1m 12s (`artifacts/qa/ui-final/crop/build.log` and `build-final.log`). Core/app unit results total 75 passes with no failures, errors or skips. Final Android lint reports zero errors and 79 warnings.

Final device instrumentation reports OK for 26 cases in 123.649 seconds (`artifacts/qa/ui-final/crop/reader-final-tests.log`): 24 executed passes and the same two optional external-file assumptions in ReaderMenuTest. All six new crop cases executed and passed. They exercise a native edge drag and persistence, all four page rotations, Cancel and Back with prior zoom/pan/automatic mode, staged automatic detection, recreation of an unapplied draft, and suppression of page-turn inputs while editing. The remaining executed cases cover reader menus, activities, directional inputs, PDF gestures and shared controls.

The first crop run failed four of six cases (`crop-tests.log`). Native input discarded the final ACTION_UP coordinate, stopping a drag short; the editor now applies that endpoint before releasing the handle. Tests also wait for the toolbar's page bounds to settle and report full gesture geometry. Expected crop values and tolerances were not weakened. Review additionally disabled Apply while automatic detection is running and guarded the handler against queued clicks.

The final PDF capture run passed all 36 PNG/XML checks across six-inch portrait (1072 x 1448, density 300, font scale 1.0) and seven-inch landscape (1680 x 1264, density 480, font scale 2.0). Evidence is in `artifacts/qa/ui-final/crop/screens-final/results.json`. Both scenarios used the final APK hash and the original emulator display settings were restored exactly. Each flow opens the native editor, exposes its tools, drags the observed left handle inward, verifies the right edge remains unchanged, cancels back to reading, and reopens contrast controls. The full-page frame, rectangular grips, left-aligned Apply and contrast rail were visually inspected. An earlier eighteen-capture portrait pass under `first-pdf` predates the gesture fix and final RTL alignment; it is not substituted for the final run.

QA used isolated synthetic books in the emulator. Its pre-isolation database, preferences and files remain backed up at `artifacts/qa/ui-redesign/emulator-data-before-isolation.tar`; the fixture library remains installed for reviewing the result.

## Harness and limits

Android 30's [stock AOSP DumpCommand](https://android.googlesource.com/platform/prebuilts/fullsdk/sources/android-30/+/refs/heads/main/com/android/commands/uiautomator/DumpCommand.java) passes app-area `Display.getSize()` dimensions to the hierarchy dumper. `scripts/NinaUiDump.java` retains the stock XML dumper/schema and uses `getRealSize()` to avoid clamping bounds near system bars. The capture script requires positive in-display bounds for required controls, using screenshot dimensions; nested WebView surfaces are deduplicated only for identical observed bounds. Bounds checks do not prove glyph wrapping or absence of visual clipping.

Pixel/density overrides simulate layout rather than a physical BOOX device. The emulator AVD's display cutout remains part of its forms and screenshots. Actual BOOX logical density, E Ink contrast, refresh, ghosting, physical button behavior and ergonomics remain unverified. Lint warnings remain outstanding; a successful build is not a warning-free or hardware acceptance result.
