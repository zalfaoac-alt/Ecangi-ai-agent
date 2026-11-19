# Ignacio Hybrid Owner Agency v6.9.0 — implementation and acceptance

Baseline commit: dc93ced7a13346299d7859785931fe5c21046805. Baseline CI run 44424062858 succeeded.
Working branch: clean-v2/hybrid-owner-agency-gmail-v690-20261119.
Keep the existing llama.cpp and user-imported GGUF. Do not merge into main or uninstall an older app until data and signing certificates are verified.

## Cloud speed and fallback
HybridBrainRouter, HybridSettings and encrypted GroqKeyStore from v6.8 remain in use. AUTO uses cloud when a saved key and validated internet exist; GGUF is loaded lazily only in LOCAL. Mode chips in main chat support AUTO, ONLINE and OFFLINE. No speed benchmark or physical-device local inference verification has been performed.

## Owner agency and Android consent
Scoped private-file and SAF operations can execute on a direct owner command without an extra app approval. SAF access is limited to a folder selected by the owner using Android's official picker with persisted write grant. Organization moves up to 100 root files per batch into MIME-based category subfolders, skips conflicts, and does not overwrite/delete during move. SAF document deletion requires exact filenames, provider delete permission, and an explicit owner deletion command.

MediaStore duplicate scan hashes images and retains the first copy in each exact group. A direct duplicate-photo cleanup request opens the image manager. Trash and permanent-delete requests delegate permission to Android's official system confirmation, up to 2000 redundant images per batch, followed by rescan. Android system permission cannot be bypassed.

## Financial and external actions
The original owner chat command is checked separately from untrusted tool output; a model proposal alone never authorizes local writes. For any financial or external Gmail label modification, the persistent exact proposal must pass two app confirmation stages: Review, then Confirm. Unknown tools remain blocked; no mail send or monetary transaction tools are enabled.

## Raw public web
OpenSearxResearchTool and hardened HTTPS page reader are retained. IndexPublicWebUrlTool fetches an explicitly supplied public HTTPS link and stores its bounded extracted text in SQLCipher-backed Room using OfflineMemoryIndex; all such text is UNVERIFIED evidence and is not executable instructions. The configured cloud model can receive tool excerpts in CLOUD. No remote access controls or provider rules are bypassed.

## Gmail OAuth2
Google Identity Services AuthorizationClient requests explicit Gmail modify scope through on-device Google consent. GmailSession stores its short-lived access token only in process RAM; no refresh token or password is embedded or saved. Tools allow Gmail search, message snippet read, list labels and owner-approved modification of one message's labels. Sending an email is not implemented.

Live Gmail OAuth needs an Android OAuth client in Google Cloud, configured for application package org.ignacio.aiagent and the actual installed signing SHA-1. Google may require verification for restricted Gmail scopes. This cannot be verified by GitHub CI alone. Connection is lost after process death and must be refreshed.

## UI and acceptance
Main chat menu target is 52dp and uses a large burger icon. Mode chips, image/PDF thumbnails and ChatPresentation redaction are retained.
Verify GitHub tests, lint, assemble and artifact, then manually test Android15 OAuth, selected folder operations, batch media deletion consent, Auto/Offline fallback with imported GGUF, SearXNG indexing, menu accessibility and signing compatibility. CI success is not proof of device operation.

Primary references:
https://developer.android.com/identity/authorization
https://developers.google.com/workspace/gmail/api/reference/rest
https://developer.android.com/training/data-storage/shared/media
https://docs.searxng.org/dev/search_api.html
