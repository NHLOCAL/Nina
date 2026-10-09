# נינה | Nina

A native Hebrew reader for Android and E Ink, based on the supplied BOOX specification. Local reading and portable backups are independent of Google services.

## Build
Use JDK 17 and Android SDK Platform 37.0 (`platforms;android-37.0`). The app targets API 36 with configured minimum API 28. Runtime verification includes API 30 and API 35. Set `ANDROID_HOME` or an ignored `local.properties` containing `sdk.dir`. On Windows use PowerShell 7:

```powershell
.\gradlew.bat :core:test :app:assembleDebug :app:lintDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## Structure
`core` holds testable portable logic; `app` holds Android integrations and the Hebrew interface. Read [implementation decisions](docs/IMPLEMENTATION.md), [acceptance evidence](docs/ACCEPTANCE.md), and [privacy](docs/PRIVACY.md) before considering a release.

## Scope
This repository is an implementation in development. A successful build is not evidence of BOOX compatibility or a completed PDF feasibility gate. Unverified acceptance items and any incomplete capabilities are listed explicitly in the acceptance record.

## Interface and data
The Hebrew interface uses bundled Heebo. Reading supports six offline serif and sans serif fonts, with font-aware restoration of logical text position. The header adapts to orientation and safe system insets. Tested display simulations cover 6, 7 and 7.8 inch BOOX resolutions and Page text scales up to 200 percent.

SAF sources stay in place. Optional ZIP bundles include notes, settings, covers and available book files; checksums and bounded extraction precede transactional restore. Native PDFium and Readium handle reading, while DOCX/TXT conversion remains local. Google Drive is optional and needs the documented OAuth project configuration.

## Validation and delivery
Verification covers 116 passing automated checks: 57 portable core tests, 13 app unit tests and 46 distinct Android 15 instrumentation tests, including both supplied Hebrew PDF and EPUB files. Focused Android 11 checks also verify reading direction, exact single-page key movement, saved text positions, RTL contents and folder navigation. The 1,000-record library test exercises actual rendering and Hebrew search. [Reader control verification](docs/qa/reading-controls.md), [latest reader check record](docs/qa/reader-polish.json), [acceptance evidence](docs/ACCEPTANCE.md), the [earlier milestone test summary](docs/qa/test-summary.json) and [screen-size results](docs/SCREEN_SIZES.md) record the separate gates and remaining physical-device/account checks.

Local builds place the APK at `app/build/outputs/apk/debug/app-debug.apk`. The delivered development copy is `artifacts/delivery/Nina-1.0-dev.apk`; generated APKs and raw captures are ignored by Git. [7-inch portrait](docs/screenshots/page-7-portrait.png), [landscape](docs/screenshots/page-7-landscape.png) and [font selection](docs/screenshots/page-7-font-picker.png) captures are retained in the repository. Interface copy is limited to actions, status and information useful for decisions.

The [browser statistics report](docs/qa/report/reading-report.html) has a Material Design inspired responsive layout, embedded Heebo, keyboard period controls, complete chart labels and print styles. The sample is an actual export from the emulator's original QA book fixtures.

## GitHub delivery
Source and its complete milestone history are hosted at [NHLOCAL/Nina](https://github.com/NHLOCAL/Nina). [Development releases](https://github.com/NHLOCAL/Nina/releases) carry the tested APK, standalone report sample and SHA256 checksums. Development APKs use the Android debug signing identity; they are not certified production releases.

[GitHub Actions](https://github.com/NHLOCAL/Nina/actions/workflows/verify.yml) runs core tests, app unit tests, Android compilation and lint on pushes and pull requests. Android emulator and physical-device checks are documented separately in the acceptance record. Official actions are pinned to immutable commits, with read-only repository permissions.
