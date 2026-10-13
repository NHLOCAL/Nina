# E-reader redesign verification

Verified on 13 October 2026 using a real Android 11/API 30 emulator. The final interface keeps the original cover proportions, gives the title the whole card width, moves book options to a small circular cover button, and shows reading progress as text only in the library. Reading has a permanent position/chapter strip below the page. Reader actions share quiet group frames and use a native window anchored to the bottom before attachment.

Delivered APK SHA256: `2B6F6305B44F431F96B25C62C675907ED99C39B3A5C0E1805BC2DF63EFAECC93`

The full matrix and 39 selected instrumentation tests used APK `7CFA4D70FA1845501CA1B682B1C680A5A253B21F57C1EC59040EC9A273554E54`. A final list-only follow-up replaced fixed miniature dimensions with intrinsic minimum dimensions, preserving the complete EPUB format label at 200 percent text. Its 75 unit tests, assembly, lint and two focused device tests passed; see [final large-text list](redesign/screenshots/large-text-list-final.png). Reader windows, cover proportions and grid metadata are unchanged by this follow-up.

## Checks

- Core: 57 unit tests passed
- App: 18 unit tests passed
- Instrumentation: 37 passed, zero failures; two optional external-publication tests were skipped because their file arguments were not supplied. The runner reports 39 selected tests
- Debug assembly and Android lint passed; lint has no errors. Warnings are retained in the generated build report
- Library search, combined filters, sorting, folder navigation, long press and removal confirmation passed
- Settings and notebook navigation, large text, font changes and passage restoration passed
- PDF page status, EPUB chapter status and DOCX heading changes survive recreation. The status strip sits outside the reading viewport
- Three consecutive menu openings were checked against the actual visible display bottom from their first drawn frame. Each first-frame bottom matched the visible display bottom at y=1590
- A real EPUB menu opening was recorded. The first and last detected visible menu frames both begin at y=458 in the 632 x 840 recording, with no intermediate top position. See [video measurements](redesign/menu-video-analysis.json)
- Primary text contrast is 17.76:1; secondary text is 8.06:1 against white and 7.46:1 against the quiet surface. Control outlines are 3.11:1. See [contrast measurements](redesign/contrast.json)

## Display coverage

| Profile | Pixels | Logical DPI | Orientation | Text scale | Result |
| --- | --- | --- | --- | --- | --- |
| 6-inch Poke5 geometry | 1072 x 1448 | 300 | Portrait | 1 | Passed |
| 7-inch Page geometry | 1264 x 1680 | 300 | Portrait and landscape | 1 | Passed |
| 7.8-inch Nova Air2 geometry | 1404 x 1872 | 300 | Portrait | 1 | Passed |
| 10.3-inch Note Air2 geometry | 1404 x 1872 | 227 | Portrait and landscape | 1 | Passed |
| 7-inch Page geometry | 1264 x 1680 | 300 | Portrait and landscape | 2 | Passed |

There are eight configurations and 140 checked captures across the library, settings, typography and reader flows. Four portrait configurations were verified in two stages: seven library/settings/appearance captures, followed by eleven reader-only captures. The reader selector was corrected to choose the long-clickable grid book when the same title also appears in the resume row. The four other configurations completed all 17 captures in one pass. The 140 matrix captures use the matrix APK fingerprint above. The final list-only follow-up has its own screenshot and fingerprint.

The script now starts a fresh activity task for each configuration, uses the outer native WebView rather than nested accessibility nodes with rounded bounds, and uses observed visible label bounds when API 30 exposes a zero rectangle for a floating-window button parent. Fresh XML is parsed before using it. The API 30 helper can report a completed dump before exiting 137; only a newly written, successfully parsed dump is accepted in that case.

[Combined summary](redesign/verification-summary.json) retains the separate gates. Raw logs, matrix results, recordings and intermediate screenshots remain local under the ignored `artifacts/qa/redesign/` and `docs/qa/redesign/` directories. Only three representative final screenshots are retained in Git; duplicate captures and raw output are ignored. Reproduce the display checks with `scripts/qa-screen-sizes.ps1`.

## Screenshots

- [Final 7-inch library](redesign/screenshots/library-7in.png)
- [EPUB action menu and permanent reading status](redesign/screenshots/epub-menu-7in.png)
- [Final list with large text](redesign/screenshots/large-text-list-final.png)

## State and limitations

Size and density overrides, font scale and both rotation settings were restored exactly after the matrix and the final manual captures: physical size 1080 x 2340 with no override, physical density 440 with no override, font scale 1.0, user rotation 0 and accelerometer rotation 1.

The emulator was restarted after an Android system crash during an earlier run; the final instrumentation completed successfully on the fresh emulator with software graphics. Screen content uses local development fixtures. The handset AVD retains its system/cutout insets while simulating the e-reader geometries. These runs verify Android layout and interactions, not physical E Ink waveform quality, BOOX firmware, hardware keys or actual device logical DPI. Live Drive synchronization and the separate production acceptance gates were not part of this UI refurbishment.
