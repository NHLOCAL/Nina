# Privacy

Nina stores library metadata, positions, sessions and annotations in private local application storage. It accesses only documents or folders selected through Android's Storage Access Framework. It does not require broad storage permissions or an account for local reading.

Google Drive is optional and uses `drive.file`. Annotation synchronization is off by default. Book files are not uploaded by default. Drive is not end-to-end encrypted storage. External search, translation and sharing transfer selected text only following the reader's explicit action.

Local backup and report files are controlled by the user and may contain private library data. Check export options before sharing them. No developer analytics endpoint is configured.

This policy must be reviewed against the final signed release and its integrations before public distribution.
