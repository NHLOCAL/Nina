# נינה | Nina

Nina is a native Android reading app with a Hebrew, right-to-left interface, designed for BOOX E Ink devices. Local reading, notes and backups work without a Google account.

**Status:** development build. Physical BOOX compatibility, the full Hebrew PDF acceptance gate and live Google Drive synchronization still require verification. See [acceptance and release status](docs/ACCEPTANCE.md).

## Features

- Read EPUB, PDF, DOCX and TXT files. EPUB uses Readium, PDF uses PDFium, and DOCX/TXT processing stays on the device.
- Keep page/percentage and available chapter information visible in a slim reading strip below the page
- Add files or scan selected folders through Android's Storage Access Framework, keeping source documents unchanged.
- Browse the library by list, grid or folder, organize shelves, edit metadata and search Hebrew library metadata.
- Save reading positions, bookmarks, highlights and notes. Choose from six bundled Hebrew reading fonts for EPUB and text documents.
- Track active reading time and progress; export a standalone HTML statistics report and notes in HTML or Markdown.
- Export and restore ZIP backups, with separate options for annotations, settings, covers and available book files.
- Optionally synchronize library metadata, reading positions and sessions through Google Drive. Notes and highlights require opt-in; book files, covers and reader settings are not synchronized.

## Install and use

The configured minimum is **Android 9 (API 28)**. Emulator QA records cover Android 11 and 15; this does not establish compatibility with every device at the minimum API level.

Download a development APK from [GitHub Releases](https://github.com/NHLOCAL/Nina/releases), then open it on your Android device and allow installation from that source when prompted. Development APKs use Android debug signing.

1. Open Nina and use the Add action to select a book or folder.
2. Open a book from the library. Use the reader menu for navigation, appearance and reading tools.
3. Use the notebook for saved annotations and Settings for backups or optional Drive connection.

After restoring a backup without book files, you may need to select the original folders again to restore access. Drive setup requires Google Play Services and a matching Android OAuth client; follow [Google Drive setup](docs/DRIVE_SETUP.md).

## Build

Requirements:

- JDK 17
- Android SDK Platform `platforms;android-37.0` and Build Tools `37.0.0`, matching CI
- `ANDROID_HOME`, or an untracked `local.properties` containing `sdk.dir`
- PowerShell 7 on Windows; Android platform-tools for `adb`

The project includes a Gradle wrapper. Run from the repository root:

```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

On Linux or macOS, use `./gradlew` in place of `.\gradlew.bat`. The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`. The app compiles against API 37 and targets API 36.

## Tests

Run unit tests and Android lint:

```powershell
.\scripts\test.ps1
```

Run instrumentation tests with a connected emulator or device:

```powershell
$env:ANDROID_SERIAL = 'emulator-5554' # Replace with the serial reported by adb devices
.\scripts\test.ps1 -Connected
```

On a fresh emulator, first open a book and dismiss Android's fullscreen hint through the UI. Instrumentation tests exercise reading engines, navigation, annotations, backups and library interactions.

[The CI workflow](.github/workflows/verify.yml) runs core and app unit tests, debug assembly and lint on pushes to `main` and on pull requests. Device tests are separate. Recorded results and remaining acceptance checks are in [acceptance status](docs/ACCEPTANCE.md) and [reader control verification](docs/qa/reading-controls.md).

## Project structure

| Path | Purpose |
| --- | --- |
| `app/` | Android app: Compose UI, Room storage, document access, readers, backups and Drive integration |
| `core/` | Portable Kotlin logic: Hebrew normalization, reading sessions, backup validation, synchronization and exports |
| `scripts/` | PowerShell build, test and screen-size QA helpers |
| `test-data/` | Local document fixtures |
| `docs/` | Setup, architecture, acceptance records and screenshots |

## Privacy and limitations

Library data is stored in private application storage. File access is limited to user-selected documents and folders. Optional Drive integration uses the `drive.file` scope; Nina does not encrypt Drive data end to end. Exported backups, notes and reports can contain private information. See [privacy](docs/PRIVACY.md).

- BOOX refresh modes and physical buttons need hardware testing; the app falls back to Android rendering when the Onyx APIs are unavailable.
- Hebrew PDF search and selection depend on the document's encoded text order. Scanned PDFs are rendered without OCR.
- DOCX support focuses on basic text structure; complex layouts and some EPUB artwork may use fallback displays.
- Library search indexes metadata. Full-book background text indexing is not implemented; in-book search is available for textual content.
- Production signing, public distribution readiness and real-account Drive acceptance remain open.

## Documentation

- [Implementation and architecture](docs/IMPLEMENTATION.md)
- [Acceptance evidence and outstanding checks](docs/ACCEPTANCE.md)
- [Google Drive configuration](docs/DRIVE_SETUP.md)
- [Screen-size QA](docs/SCREEN_SIZES.md) and [typography](docs/TYPOGRAPHY.md)
- [Third-party dependencies and license review](docs/THIRD_PARTY.md)
- [Sample exported reading report](docs/qa/report/reading-report.html)
