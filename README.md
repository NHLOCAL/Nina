# נינה | Nina

A native Hebrew reader for Android and E Ink, based on the supplied BOOX specification. Local reading and portable backups are independent of Google services.

## Build
Use JDK 17 and Android SDK 36. Set `ANDROID_HOME` or an ignored `local.properties` containing `sdk.dir`. On Windows use PowerShell 7:

```powershell
.\gradlew.bat :core:test :app:assembleDebug :app:lintDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## Structure
`core` holds testable portable logic; `app` holds Android integrations and the Hebrew interface. Read [implementation decisions](docs/IMPLEMENTATION.md), [acceptance evidence](docs/ACCEPTANCE.md), and [privacy](docs/PRIVACY.md) before considering a release.

## Scope
This repository is an implementation in development. A successful build is not evidence of BOOX compatibility or a completed PDF feasibility gate. Unverified acceptance items and any incomplete capabilities are listed explicitly in the acceptance record.
