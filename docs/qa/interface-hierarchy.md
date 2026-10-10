# Interface hierarchy verification

Verified on 2026-10-10 against source based on `985c7e4b2f89e46e7b4b70ee9b1ed7f5dfde81df`.

## Scope

- Named Library filter, sort and view controls; saved destination state.
- Grouped Settings destinations and shared reading-input controls.
- Staged global reading-appearance editors with explicit format scope.
- Hierarchical reader menus, saved marks, appearance panels and nested Back behavior.
- Focused Compose instrumentation coverage for these routes and state transitions.

The change does not alter storage schemas, synchronization, authentication, reading engines or dependencies.

## Build and static checks

The following tasks passed, including a final pre-publication invocation:

```sh
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
```

- 70 JVM unit tests: 57 core and 13 app; zero failures, errors or skips.
- Android lint: zero errors and 61 warnings.
- Application and instrumentation APKs compiled successfully.
- All 106 recorded build inputs were unchanged after runtime QA and before publication.
- Tested debug APK SHA-256: `5f3f8da5305915510b879f43cbee6c90bb22aa2b7b62bfc8d3945b4db28015e6`.

The local build used JDK 17, Gradle 9.5.0 and the project's configured Android SDK. Generated APKs, local toolchains and raw emulator output are not committed.

## Manually observed emulator flows

Runtime checks used the official AOSP API 35 x86_64 image with software graphics and CPU emulation. The primary profile was 1264 x 1680 pixels, logical density 300 dpi and font scale 1.0. The accessibility check used 1680 x 1264 landscape and font scale 2.0. The logical density is a test assumption, not a measured BOOX device value.

1. The populated Library exposes named controls and both synthetic test books.
2. Settings displays the new groups. Global appearance explains the shared EPUB/TXT/DOCX scope and PDF font distinction; Cancel returns to Settings.
3. The shared reading-input page opens real tap-zone, key-mapping and refresh controls; Back returns to Settings. Unsupported E Ink refresh is explicitly identified on AOSP.
4. The native PDF reader opens with book context, navigation, saved marks, Add bookmark, fit controls and display settings.
5. At 200% text in landscape, the Contrast slider and Apply/Cancel remain reachable. Cancel preserved 100%; Apply persisted 118%; the value was restored to 100% afterward.
6. A bookmark saved on page 1 was retrieved from page 2 and returned to page 1.
7. Android Back from Contrast returned to PDF display within the panel.

Only repository synthetic fixtures were used. No user account was signed in.

## Coverage limits

- Instrumentation tests compiled but did not execute successfully. Two baseline attempts stopped at Android startup ANR before any JUnit test began. No instrumented green or assertion-red result is claimed.
- The EPUB WebView renderer also crashed with SIGTRAP on the baseline on this software-emulated host. EPUB/TXT/DOCX runtime rendering and full reader-history coverage remain unverified here.
- Individual key-mapping and input-persistence operations were not manually exercised.
- Other Android API levels, phone profiles and the complete 18-profile matrix were not run for this change.
- Physical BOOX compatibility, E Ink waveforms, performance and battery behavior remain untested.

These targeted checks do not replace the broader acceptance gates in [ACCEPTANCE.md](../ACCEPTANCE.md).
