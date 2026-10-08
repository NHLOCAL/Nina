# Nina

<!-- impeccable:product-schema 1 -->

## Platform
android

## Stack
Kotlin, AndroidX, Jetpack Compose, Room, WorkManager, Readium, SAF. Selected in the user's supplied specification.

## Users and purpose
Hebrew readers using an ONYX BOOX Page, Android 11 and a 7 inch E Ink display. Read local EPUB, PDF, TXT and DOCX without an account or network, retain reading history and annotations, and export portable data.

## Operating context
Internal storage and microSD folders selected through Android's document picker. Physical page buttons, portrait and landscape. Optional Google Drive integration, independent offline HTML reports for a computer.

## Brand commitments
The name is נינה (Nina). Hebrew first, complete RTL interface, readable in grayscale, no reading animations by default. No invented library counts or reading statistics.

## Evidence on hand
`docs/BOOX_Hebrew_Reader_SPEC_v1.0.md` is the user's supplied requirements source. An empty repository and local Android SDK are available. No physical BOOX or authorized Google account was supplied.

## Principles
Persist locally before any cloud action. Never delete source books as a side effect. Retain unavailable sources and reading data. Validate complete backups before a transactional import. Report unverified capabilities honestly.

## Accessibility
Visible text labels, high contrast, 48 dp touch targets, scalable typography, no color-only state, controls without complex gestures.
