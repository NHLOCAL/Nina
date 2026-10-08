# Optional Google Drive synchronization

Nina works locally without a Google account. The settings screen starts Google's authorization flow only after the user presses Connect Drive or manual Sync. Background work never displays an account picker or consent dialog. BOOX devices without working Google Play Services can use local ZIP backups instead.

## Google Cloud configuration

1. Create or select one Google Cloud project and enable the Google Drive API.
2. Configure the OAuth consent screen, application name, support contact and privacy policy. During external testing, add the Google accounts that will test Nina as test users.
3. Register an Android OAuth client with package name `org.nina.app` and the SHA-1 fingerprint of the certificate that signs the installed APK. Debug and release certificates require matching clients. With Play App Signing, register the distribution signing certificate as well.
4. Obtain fingerprints with `./gradlew :app:signingReport` or Android Studio's signing report. Do not put a signing key or OAuth secret in source control.
5. Install the correctly signed application on a device with Google Play Services and a Google account, then press Connect Drive in Settings.

The application requests only `https://www.googleapis.com/auth/drive.file`. It uses the native Google Identity AuthorizationClient and the Android OAuth client configured for the package and signing certificate. This installed application flow does not require a web client id, client secret, developer server, refresh token or `google-services.json`.

An OAuth developer error usually means that the package/certificate client does not match the installed APK or consent configuration is incomplete. A Drive HTTP 403 can also mean the API is disabled, consent restrictions apply, or a quota limit was reached. HTTP 418 or certificate failures may come from Netfree filtering: configure the device's filtering certificate and permitted Google services without weakening HTTPS validation.

## Stored data and account boundaries

Nina creates a visible folder named `Nina Reading Data`, with private application properties marking its purpose and schema. Folder discovery uses those properties, and the local device saves the folder id. Renaming the folder is safe. The current authorized account's folder list validates the saved id before reuse. Receipt sets and pending upload files belong to that folder id, so changing accounts does not reuse upload receipts from another Drive.

`drive.file` allows access to files that this application creates or that the user explicitly grants to it. A fresh device must use clients belonging to the same Google Cloud OAuth project to discover existing application-created folders. Merely naming a folder `Nina Reading Data`, creating a new project, or placing arbitrary files in a folder does not grant this scope access to them. Nina currently discovers its own marked folders; it does not implement Google Picker for arbitrary folders. If several marked folders exist, it reads their journals together, uploads to the saved id or a deterministic first id, and never deletes the others.

The operation journal contains book metadata, shelves, reading positions, reading sessions, and explicit deletion records. It never uploads the SQLite database, book files, covers, local file URIs or reader preferences. Notes and highlights require the separate opt-in setting. They use separate chunks so disabled devices skip those downloads and uploads. Disabling notes synchronization does not delete previously synchronized notes from Drive or from the device. Google Drive storage is not end-to-end encrypted by Nina.

Access tokens exist briefly in memory and in Google's managed token cache. Nina does not write them to preferences, pending files, logs or backups. Disconnect first stops local synchronization and cancels work, then requests revocation through Google. Google's revocation API requires an account identifier: Nina reads the current Drive user's email transiently with its existing Drive scope and never saves or logs that identifier. It leaves reading data and cloud chunks intact. If revocation fails offline, Nina reports that local synchronization stopped and that Google access still needs to be revoked through the account's connected-app settings.

## Reliability and verification

Immutable JSON chunks include schema version 1, deterministic content identity and SHA-256 checksums. Downloads are bounded to 1 MiB per chunk and 256 operations. A run accepts at most 64 MiB of new chunk downloads and 100,000 incoming operations; a clear error leaves existing data intact when limits or validation fail. Every new chunk is validated before remote operations are applied in one database transaction. BOOK operations replay before positions and sessions; repeated operation ids are idempotent and identity reuse with changed content is rejected by the reducer. Backup records predating the journal receive stable seed operations, allowing a fresh device to reconstruct the library.

Pending chunks are saved locally before upload. Before each upload or retry, Nina searches for the deterministic chunk id and validates an existing remote chunk instead of creating it again. Successful uploads and imports receive persistent receipts only after success. A crash after database commit but before receipt persistence safely replays the same operation ids. Multiple devices append files and do not overwrite or compact cloud history. Folder creation can race on first setup and create more than one marked folder; subsequent synchronization merges journals from all accessible marked folders so that this race does not permanently split devices' histories.

The application tries synchronization on open, after a finalized session, and when the default network becomes available while the main screen is foregrounded. WorkManager uses connected-network constraints, exponential backoff starting at 30 seconds, up to six retries per immediate request, and a six-hour periodic request. A waiting connected-network request can run when connectivity returns. Android may delay work for battery restrictions or force-stop; manual sync and opening the app remain available. Authorization requiring new consent suspends background work and asks the user to reconnect in Settings. Status distinguishes the last attempt, last completed success, pending eligible operations and errors.

Codec unit tests cover checksum tampering, unsupported schema, bounded chunks, duplicate identities, malformed UTF-8, private-data exclusion and replay from a fresh device. Compilation and these tests do not verify live OAuth or Drive access. No Google test account or configured Cloud project was supplied during implementation. Before claiming cloud acceptance, test real consent, folder rediscovery on a second device, concurrent independent edits, note opt-in/out, tombstones, offline upload recovery and revocation with correctly configured debug/release signatures.

## Primary references

- [Google Identity authorization on Android](https://developers.google.com/identity/authorization/android)
- [AuthorizationClient API](https://developers.google.com/android/reference/com/google/android/gms/auth/api/identity/AuthorizationClient)
- [Drive account information with the existing Drive scope](https://developers.google.com/workspace/drive/api/reference/rest/v3/about/get)
- [Drive OAuth scopes and per-file access](https://developers.google.com/workspace/drive/api/guides/api-specific-auth)
- [Drive multipart uploads](https://developers.google.com/workspace/drive/api/guides/manage-uploads)
- [Drive search queries and appProperties](https://developers.google.com/workspace/drive/api/guides/search-files)
- [Create an Android OAuth client](https://developers.google.com/identity/protocols/oauth2/native-app#android)
