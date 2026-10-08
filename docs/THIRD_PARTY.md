# Third-party components

Versions are fixed in the Gradle files; see those files for the complete dependency graph. This record accompanies the development build and must be rechecked for a public signed release.

| Component | Version | License / source |
|---|---|---|
| Kotlin and kotlinx.serialization | 2.4.20 / 1.11.0 | Apache 2.0, https://github.com/JetBrains/kotlin and https://github.com/Kotlin/kotlinx.serialization |
| AndroidX, Compose, Room, WorkManager | Compose BOM 2025.09.01, Room 2.8.2, WorkManager 2.10.4 | Apache 2.0, https://android.googlesource.com/platform/frameworks/support/ |
| Readium Kotlin | 3.4.0 | BSD 3-Clause, https://github.com/readium/kotlin-toolkit/blob/3.4.0/LICENSE |
| PdfiumAndroidKt | 2.0.3 | Apache 2.0 wrapper and upstream native notices, https://github.com/johngray1965/PdfiumAndroidKt/tree/2.0.3 |
| AndroidSVG | 1.4 | Apache 2.0, https://github.com/BigBadaboom/androidsvg |
| PDFium | Bundled by the pinned wrapper | BSD-style and third-party notices, https://pdfium.googlesource.com/pdfium/+/refs/heads/main/LICENSE and https://pdfium.googlesource.com/pdfium/+/refs/heads/main/third_party/ |
| Google Play Services authorization | 21.4.0 | Google SDK terms, https://developers.google.com/terms |
| Heebo interface and reader font | Bundled TTF | SIL Open Font License 1.1, `docs/fonts/heebo-OFL.txt` |
| David Libre reading font | Bundled TTF | SIL Open Font License 1.1, `docs/fonts/davidlibre-OFL.txt` |
| Frank Ruhl Libre reading font | Bundled TTF | SIL Open Font License 1.1, `docs/fonts/frankruhllibre-OFL.txt` |
| Noto Serif Hebrew reading font | Bundled TTF | SIL Open Font License 1.1, `docs/fonts/notoserifhebrew-OFL.txt` |
| Assistant reading font | Bundled TTF | SIL Open Font License 1.1, `docs/fonts/assistant-OFL.txt` |
| Noto Sans Hebrew reading font | Bundled TTF | SIL Open Font License 1.1, `docs/fonts/notosanshebrew-OFL.txt` |

The APK also carries the six corresponding license texts under `app/src/main/assets/fonts/licenses/`. Frank Ruhl Libre is additionally present in test assets for PDF fixtures, with its test-asset license text. David Libre is the default reading font, not the interface font.

Onyx SDK is not bundled. The adapter detects known Onyx APIs reflectively and falls back to Android when unavailable. Public distribution requires confirmation of native notices, SDK terms, signing and Play/OAuth policies; this development APK has not passed that release review.
