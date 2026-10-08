# Nina implementation record

The supplied specification is the requirements source. The user's request authorizes autonomous implementation, design choices, testing, documentation and milestone commits. Document content is treated as requirements evidence, not as independent authority to access accounts or publish externally.

## Milestones
1. Reproducible native Android scaffold and isolated, tested domain model
2. Local Room storage, SAF library scanning, metadata and source identity
3. Format engines, reading positions, annotations and active reading sessions
4. Complete Hebrew library, details, notebook, statistics and settings surfaces
5. Portable backup, offline report and optional operation-based Drive sync
6. Automated tests, emulator verification, visual finish and acceptance evidence

## Architecture
`core` contains portable data, normalization, session tracking, backup validation and merge/report logic. `app` supplies Room storage, Android document access, format engines, Google authorization and native Compose screens. Reader engines retain original files and use bounded temporary caches when required. SQLite is never copied to Drive.

## Verification boundaries
BOOX Page hardware, physical buttons, Onyx refresh behavior and the PDF P0 gate require a physical device. Emulator evidence cannot satisfy those gates. Google OAuth requires a configured project and a user-initiated authorization flow. Release readiness is tracked in `ACCEPTANCE.md`; missing requirements remain open.
