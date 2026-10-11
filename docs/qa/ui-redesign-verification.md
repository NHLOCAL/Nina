# Compact native UI verification

Recorded 11 October 2026 (Asia/Jerusalem). This evidence applies to the compact revision on an Android API 30 emulator. Earlier results under `artifacts/qa/ui-redesign` belong to the superseded spacious iteration and are not compact acceptance results.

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

EPUB capture is still in progress and is not counted as passing here. Each completed run records the APK hash above. Adjacent PNG/XML files retain the captured visual and accessibility evidence.

Two earlier compact harness runs failed in `sizes-baseline` and `sizes-text`. Compose exposed the location description on a child rather than the clickable row, then exposed the number description beneath its EditText ancestor. The harness now resolves those actual ancestors before checking/tapping. The final TXT run completed cleanly. The failed run logs remain evidence of those harness errors, not passing captures.

## Harness and limits

Android 30's [stock AOSP DumpCommand](https://android.googlesource.com/platform/prebuilts/fullsdk/sources/android-30/+/refs/heads/main/com/android/commands/uiautomator/DumpCommand.java) passes app-area `Display.getSize()` dimensions to the hierarchy dumper. `scripts/NinaUiDump.java` retains the stock XML dumper/schema and uses `getRealSize()` to avoid clamping bounds near system bars. The capture script requires positive in-display bounds for required controls, using screenshot dimensions; nested WebView surfaces are deduplicated only for identical observed bounds. Bounds checks do not prove glyph wrapping or absence of visual clipping.

Pixel/density overrides simulate layout rather than a physical BOOX device. The emulator AVD's display cutout remains part of its forms and screenshots. Actual BOOX logical density, E Ink contrast, refresh, ghosting, physical button behavior and ergonomics remain unverified. Lint warnings remain outstanding; a successful build is not a warning-free or hardware acceptance result.
