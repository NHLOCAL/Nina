# Acceptance and release status

Nina is a functioning development build, not a certified BOOX 1.0 release. The supplied specification's P0 hardware/PDF gate and all P1 items must be satisfied before that release claim is made. Testing evidence below separates implemented behavior from physical-device and account-dependent checks.

## Automated evidence

The complete native integration gate passed 79 tests: 42 portable core tests, 11 app unit tests, and 26 Android instrumentation tests on an Android 11/API 30 emulator. The same reading-engine paths also passed on Android 15/API 35 before the last font expansion. The browser-report redesign adds three export regressions, bringing the portable core total to 45. All 45 core and 11 app unit tests, build and lint passed on the latest report build. The 26 native instrumentation results remain from the preceding reader gate, making 82 distinct passing checks across these gates. Lint reports zero errors and 63 warnings, including Kotlin extension suggestions, dependency versions, custom drawing allocations, WebView renderer recovery and custom-touch accessibility. A passing lint task does not mean all warnings were resolved. [The test summary](qa/test-summary.json) records the separate gates and final APK hash.

The screen matrix covers 18 size/density/text-scale scenarios; it found one 6-inch landscape horizontal-inset defect. Its correction passed the three targeted follow-up scenarios, including both Page 7-inch orientations. Subsequent focused emulator captures checked the simplified interface copy and neutral Material containers. See `SCREEN_SIZES.md` for original and follow-up hashes, measurements and screenshots.

Coverage includes Hebrew original search offsets, marks and mixed text, monotonic activity/inactivity and finalized sessions, ZIP checksums/path/size/schema validation, repeated transactional restore, source hash identity and cloud recovery relinking, changed-source isolation, author/FTS reindexing, causal journal replay/conflicts/tombstones and restored metadata publication. Native tests exercise actual Readium EPUB rendering/navigation/locator restore, PDFium native Unicode search/selection rectangles, PDF view state/highlight restore, scanned and malformed PDF, DOCX conversion and XML/ZIP rejection.

Native font tests load all six actual font faces, switch a face through the actual reader menu, and restore the same logical passage after reflow and recreation. This exposed and corrected the Android 11 hidden-navigation input consumer, asynchronous settings display, and compatibility with older WebView DOM methods. No test result is treated as proof of a physical BOOX refresh, button scan code, ARM-specific native behavior or real Drive transfer.

A Compose instrumentation test imported 1,000 generated book records into the local repository, observed the populated library, searched for one Hebrew title and verified that the Add action remained visible. Its single API 30 emulator run logged 3,324 ms for import, 2,096 ms until the library count appeared and 1,691 ms until the filtered result appeared. These are emulator observations, not physical BOOX latency targets or a representative 1,000-file SAF scan.

## Manual workflow evidence

On the API 35 emulator, the system folder picker authorized only the original `Download/Nina-QA` test folder. Background scan found five EPUB/PDF/TXT/DOCX fixtures. Opening DOCX displayed Hebrew paragraphs and mixed Latin/numbers, a native reader menu created a bookmark, and it appeared in the notebook after returning to the library. Screenshots cover empty/populated library, notebook, document reader, statistics and landscape layout. Font-scale 200% keeps the Add action available and the longer empty-state content scrollable.

## Required acceptance checks

| IDs | Implemented evidence | Remaining acceptance |
|---|---|---|
| AC-01, AC-19 | Genuine EPUB navigator, nonanimated turns, input mapping, Onyx reflection with Android fallback | Physical BOOX Page RTL, physical buttons, partial/full refresh and performance |
| AC-02 | Hebrew normalizer, native EPUB diacritic-insensitive search, Room FTS metadata search | Broader Hebrew and mixed-book corpus |
| AC-03, AC-04 | PDFium native word search/copy and normalized rectangles; stored highlight/view state after recreation | Full PDF P0 gate on BOOX and paragraph/mixed reading-order corpus |
| AC-05 | Scan rendering, zoom, rotation, crop and contrast controls; source stays separate | Visual contrast verification and source checksums across representative scans |
| AC-06 | SAF trees, source availability records, hash relinking, unavailable/changed source retained | Actual microSD removal during reading and restored grant behavior |
| AC-07 | Author editing reindexes metadata; original session durations survive | More grouping fixtures and manual author edits on BOOX |
| AC-08 | Monotonic foreground/screen/inactivity tracker, checkpoint/finalization and crash recovery tests | Real BOOX power button, long suspend and forced-process-stop corpus |
| AC-09, AC-10 | Checked ZIP, transactional import, repeated IDs remain unique, pre-restore recovery point | Uninstall/reinstall round trip through a user-selected storage provider |
| AC-11, AC-12, AC-13, AC-20 | Operation codec/reducer/retry design, conflict versions shown, annotations excluded by default and unfinished sessions excluded | Real two-account/device OAuth setup, network cuts and ambiguous upload retries |
| AC-14 | Actual API35 SAF export opened in Chrome; Material layout, embedded font/license, RTL labels, all four periods and keyboard behavior passed; desktop/mobile/7-inch-width checks; final RTL-alignment capture | Direct file-protocol launch is blocked by the browser tool; print-media emulation is unsupported; real printer output unverified |
| AC-15 | Explicit Copy/Share/Translate/Web/PROCESS_TEXT actions and Kiwix discovery/fallback | Installed external application matrix on BOOX |
| AC-16 | Cancellable background scan and hash identity reuse; 1,000-record Compose library/render/search test on an emulator | Mid-scan cancellation/resume with 1,000 actual files and provider faults; physical BOOX responsiveness |
| AC-17 | Room schema exported, no destructive migration fallback, old optional JSON fields decode by defaults | Actual future database migration suite before a schema upgrade |
| AC-18 | Library/reading/notes/ZIP/report independent of Drive connection | Google-services-absent physical device and reinstallation |

## PDF P0 decision

PDFium 2.0.3 is the current candidate. Native APIs provide text characters, ranges and page geometry, unlike a render-only implementation. Fixture tests prove those paths on API 30. They do not establish all Hebrew reading orders: some PDFs encode words or mixed text in unexpected order. Nina warns about this limitation instead of reversing arbitrary strings or claiming certainty.

`PDF-GATE-01` through `PDF-GATE-06` remain open for BOOX Page corpus, memory/latency measurements and final native-license review. The engine is not described as a proven complete P0 choice.

## Explicit implementation gaps

- Full-book background text indexing and pause/storage controls are P2 work. Room FTS4 is wired to title/author/series/tags; search inside open textual books is implemented
- DOCX complex layout, SVG filters and EPUBs depending on unsupported external artwork can require fallback displays. Basic paragraphs/headings/emphasis/list markers/direction and bounded cover extraction are implemented
- Physical Onyx SDK integration is detected when supplied by a compatible firmware but the SDK is not bundled. The safe Android fallback is implemented
- The initial Room schema is version 1. A future schema version requires an explicit tested migration; this build contains no fictitious prior-version migration
- Public signing, OAuth project registration, complete native third-party notice review, Google Play publishing and physical performance targets have not been completed

These gaps remain open rather than being hidden behind passing unit tests. See `DRIVE_SETUP.md`, `SCREEN_SIZES.md`, `TYPOGRAPHY.md` and `THIRD_PARTY.md` for reproducible setup and technical boundaries.

## Completed follow-up capabilities

EPUB cover metadata, DOCX thumbnails, native PDF title/author and first-page thumbnails are extracted locally. Raster images and static SVG covers are converted into bounded JPEG metadata, with transparent artwork composited on white. No source file changes. Optional book/cover ZIP entries are streamed, hashed and validated before import; file moves happen before the Room transaction commits. Failed file commit rolls back all rows and the FTS index. Imported private book copies and source identifiers are reused on repeated import. Backup selection independently controls annotations, settings, covers and available book files.

Book start and completion dates can be corrected in metadata without rewriting session duration. A clearly labeled pace estimate uses book progression per active hour; it does not infer word counts from PDF pages.

## Browser statistics evidence

The original browser check exposed clipped SVG date and book labels. The redesigned report places complete, wrapping labels in HTML beside the SVG bars. The actual [final SAF export](qa/report/reading-report.html) includes one measured reading session from the emulator's original test fixtures, bundled Heebo and its OFL notice. No note body or external resource was found.

The [full responsive review](qa/report/full-review/viewport-evidence.json) checked widths 1440, 390, 674 and 1264 px; [keyboard evidence](qa/report/full-review/keyboard-evidence.json) covers all four periods and RTL arrows/Home/End. [A medium-width follow-up](qa/report/medium-followup/viewport-evidence.json) checked balanced cards at 896 px and focus styling. [The final review](qa/report/final-review/results.json) checked the delivered APK and corrected right alignment of numeric values. The [retained screenshot](screenshots/statistics-report-desktop.jpg) comes from that final export.

Chrome rendered the unchanged exported file through a task-only loopback server. Direct `file://` navigation was blocked by the browser tool's URL policy; no bypass was attempted. Print CSS and print event handlers are present, but that connector does not support print-media emulation. Browser viewport was reset and each task-only server was stopped after capture. These checks do not establish physical BOOX browser behavior.
