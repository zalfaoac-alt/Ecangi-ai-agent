# Eagle EAG-001: controlled signing transition, not authorization

**NO-GO. This plan does not create a key, sign a production package, transfer owner data, or authorize installation.** Review the product and rollback evidence first. Only the owner can separately authorize signing migration or release.

## 1. Trust baseline

- A v2 check proves which certificate signed the bytes; it does not make a public debug signer trustworthy. Current standard and isolated trial signing lineage is unsuitable for production. Record the SHA-256 of both the file and the certificate against an exact build; keep test and eventual production signer clearly separate.
- Prefer a new, separately named package with an offline production signer, not an in-place update from a known public signer. The old installation stays untouched. Assess app ID, package-scoped data/permissions, backup provider URI grants, and integrations for the new ID. Do not reuse the app ID of a proof-only trial for live owner data.
- Do not infer trust in a new APK merely from GitHub CI status or a certificate string shown by the old installation. Confirm the intended signing fingerprint via a separately authenticated owner-approved channel. Never publish a private key, passphrase, backup or URI token. Production key custody, encrypted offline recovery copies, and who may sign must be decided with the owner before creating any asset.

## 2. Synthetic rehearsal before any owner data

1. Seed test fixtures covering active and trashed explicit notes and facts, summaries, projects, active and trashed conversations, and legacy input. Inventory nonportable data separately: device-key material, model credentials, attachments and local file URIs, runtime approvals, idempotency/dispatch records, live tasks, scheduled work and Android permissions are **not** inferred to migrate. Use new consent for permissions and links; do not restart old queued/external actions. Report excluded data explicitly instead of silently saying “everything moved”.
2. Export sealed test data to a local folder, not a synced destination. Verify each retained backup generation is decryptable, schema-valid, bounded and matched to its expected IDs/counts and contents. Test interrupted write, corrupt source and historical copy together, wrong passphrase, missing key, damaged package, and failure at each restore stage. Preserve both source files and last known-good sealed backup; don't overwrite when health is unresolved.
3. Install the eventual candidate only into a clean, separate synthetic destination after authorized signing. Verify the file's SHA-256 and Android certificate separately, and record exact commit, app ID, version, installed APK SHA, signature scheme, signer SHA-256, and artifact IDs. Use the SDK's `apksigner verify --verbose --print-certs`. Validate on Android 14 and 15, and on Realme C67 before operational acceptance; a standard APK is not an isolated proof.
4. Restore with the passphrase, not by copying the old Keystore or app sandbox. Validate complete post-restore contents, tombstones, secret exclusions and restart durability after a second fresh process. Deliberately interrupt the final restore stage and prove no surface serves a mixed snapshot. Verify no real action, send, alarm or forced re-dispatch can result from restore. If any expected record, destination, or backup version differs, stop. Recover the synthetic destination or repeat independently before moving on.

## 3. Owner confirmation, rollback and acceptance

- Approval checkpoint A: owner accepts the signing/data-step scope and recovery plan before any production key creation, signing transition or owner data movement. Protect the current app from changes; don't uninstall it and don't remove its storage.
- Approval checkpoint B: before touching owner data, confirm two verified encrypted copies, passphrase availability through an approved secure channel, and one proven independent restore in a clean profile. Capture counts and identifiers locally and without exposing private content. Verify old data remains readable and intact throughout.
- Import into the new application beside the existing one without enrolling background tasks, starting external connectors, or reusing an authorization. Restore credentials using original official sign-ins only when separately authorized.
- Rollback is to keep the old installation untouched and stop using the new package if anything is wrong. Do not overwrite or delete either old app or sealed backup to clear an error. If signers differ from the trusted record, the restore remains inconsistent, or consent is missing: stop and preserve evidence; no promotion.
- Approval checkpoint C: accept on Realme with independently reviewed exact build evidence; the owner chooses migration/promote separately. This plan and a successful rehearsal do not close EAG-001.

Official references: [Android app signing](https://developer.android.com/studio/publish/app-signing), [Android Keystore](https://developer.android.com/privacy-and-security/keystore), [APK signature verification](https://developer.android.com/tools/apksigner).
