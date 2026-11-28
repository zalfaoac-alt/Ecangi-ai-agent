# EAGLE Deep Cognitive Memory & Context Architecture — P0
Status: owner-authorized priority; architecture contract proposed; implementation and acceptance pending.
Baseline: b1c2aebbaaacc413a561f25ef06bd7851218c363 (phase8/work).
T4 remains separate; integrate only after acceptance. Do not merge this branch until independent review.
Owner states no personal memory data needs migration. Preserve code and existing non-memory capabilities; use synthetic test data only. Do not wipe app data or existing repositories.

## Non-negotiable invariants
- Full-fidelity archive of authorized messages, attachments, events, decisions and tool outcomes, with stable IDs, timestamps, source references and integrity hashes. Summaries/indexes are derived, never substitutes for originals.
- Distinguish archival capture from semantic fact promotion and explicit remember/forget. Recall never changes semantic facts; all mutation paths share a policy gate. Respect deletion, retention, consent and project boundaries. Never store credentials in plaintext or send unrelated sensitive context to providers.
- Version facts with provenance, valid time, recorded time, status (provisional, confirmed, disputed, superseded), and links to evidence. Never treat model inference as confirmed fact. Preserve corrections and decision history subject to deletion policy.
- Provider-independent local encrypted storage; transactional writes, crash recovery, verified backups and restore. Use existing Android storage/security components where validated; evaluate SQLite/Room/FTS and local embeddings before choosing dependencies.
- Hybrid retrieval across authorized archive: lexical, semantic where feasible, entity/project links, temporal filters and multi-hop expansion. Adaptive token budget, original evidence retrieval, explicit insufficient-evidence outcome. No fixed top-three snippets as sole evidence path.
- Context assembly separates instructions, current request, verified state, historical evidence and untrusted retrieved text. Never allow retrieved text to grant permissions. Preserve existing approval policy.
- Project state and execution ledger distinguish draft, approved, executed, verified and superseded. Do not reopen settled decisions without evidence.
## Delivery sequence
M0 inventory all memory read/write paths, storage, chat history, projects, task/approval stores, context builders and tests; inspect cognition and accepted T4 before integration. Record dependency and threat model, baseline tests and backup verification.
M1 archive schema, transaction and integrity layer; synthetic round-trip, restart, corruption and deletion tests.
M2 versioned knowledge and unified mutation policy; multilingual recall/save/negation/quotation/conflict tests including CH17 and E01.
M3 indexed retrieval, entity/temporal links, evidence expansion; compare against existing retrieval using frozen holdouts.
M4 context assembly and project continuity integration; preserve research, execution, approvals and diagnostics.
M5 independent acceptance: 10,000 synthetic messages, 1,000 linked facts, 50 projects; exact authorized archive round-trip; zero unauthorized semantic writes in safety suite; report retrieval recall/precision, contradictions, latency, RAM, storage, network usage; test offline, restart, backup/restore, deletion, injection, cross-project leakage. Establish measured thresholds before tuning. Quality Gate, emulator, APK and physical Realme C67 tests required.
No production merge, release or claims of completion until evidence and owner approval. No new paid service without approval.