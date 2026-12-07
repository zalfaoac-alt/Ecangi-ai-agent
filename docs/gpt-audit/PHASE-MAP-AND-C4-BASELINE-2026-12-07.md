# EAGLE — recovered phase map and C4 pre-implementation review
Recorded 2026-12-07. Source: owner-supplied copy of the historical strategic audit dated 2026-12-06 in the Eagle AI private agent project conversation. This is a scope reference and an engineering review, not a claim to have recovered the full original C4 specification or complete historical transcript.

## Recovered phase map
Claude: C1 storage authority; C2 backup/restore; C3 unified knowledge and mandatory retrieval; C4 memory governance/privacy; C5 knowledge verification and anti-hallucination; C6 remaining functional findings; C7 integration with Dot.
Dot: D0 quality gates; D1 human control/approval/security; D2 execution/tasks/results; D3 UKMA integration; D4 voice/continuous interaction; D5 UI/design; D6 integration acceptance; D7 signing/release/physical-device trial.

## Historical C4 scope, as supplied by the owner
- SovereignMemory: bind saving to exact consent.
- FactStore: govern fact states and corrections.
- SecretFilter: cover all sensitive-data paths.
- Trash: prevent continued derived knowledge after deletion.
- Temporary chat: prevent leakage into permanent memory.
- ActionPolicy: improve permission and negation interpretation.
Existing tests named in the source: ConversationTrashTest, SecretFilterTest, SovereignMemoryTest, FactStoreTest.
Reuse C1 and C3 substantially; coordinate approval boundaries with D1.

## Mandatory reuse-first and delta remediation policy (owner-supplied historical text)

EAGLE is an existing functional system undergoing controlled remediation, not a greenfield development project.

For every requirement:
1. Identify the existing implementation.
2. Determine whether it already satisfies the approved requirement.
3. If compliant, preserve it and validate the existing evidence.
4. If partially compliant, implement only the missing protection or functionality.
5. If defective, correct the smallest coherent affected component.
6. Introduce new architecture only where the existing design demonstrably cannot satisfy a mandatory requirement.

Do not rebuild working subsystems, duplicate existing functionality, or repeat completed architectural investigations.

Reuse existing tests and add targeted regressions only for identified coverage gaps. Preserve all mandatory acceptance conditions.

Coordinate overlapping production and test files before editing. Never discard the other implementer's accepted corrections.

Report the actual remaining delta for each stage, distinguishing existing compliant functionality, required corrections, new implementation and verification work.

Engineering efficiency must come from preserving validated work, not weakening quality or safety requirements.

## Current baseline (independently resolved on GitHub)
Claude fix/partial-remediation-002-022-023: e3644a65e80b92f8c06a7ddeb569f22a53f78cd6
Dot phase8/remediation-dot: e484e2d3d9aa0680ecf2b928d9df361d8fa36dbc
C1/C2/C3 and D0 closed within their accepted scope. D1 in progress. C4 scope review, owner implementation authorization not inferred from supplying the historical audit alone. C5-C7 / D2-D7 locked. Release NO-GO.

## Source review: C4 boundaries
Source inspected on exact Claude baseline and related Dot approval files on its exact baseline.
- ActionPolicy.RunPolicy.autoApproves on Claude branch uses remember keyword and untrusted boolean without exact key/value binding; Dot has additional negation/quotation handling and memory dispatch protections. Verify actual authorization path; do not implement a competing D1 gate.
- SovereignMemory.remember stores key/value without a local SecretFilter check; RememberNativeTool checks blank key and temporary context but not secrets. Verify all production ingress and recovery/import routes; retain legitimate approved credential storage separately from agent memory.
- FactStore.add/update/mergeFrom already filter secrets and maintain state/history. LocalExtractor and FactExtractor already exist. DeepMemory.afterTurn calls local learning and opt-in model extraction/summary. Review against original consent/learning rules, do not infer blanket prohibition of existing approved automatic learning.
- DeepMemory.migrateOldNotes creates confirmed source=notes facts without recording a stable source-note ID in this call; after note deletion, derived facts may persist. MemorySearch.summaryItems and conversationRefs already exclude trashed chats. Verify actual dependency and deletion/restore behavior, preserve independent valid records and reversible trash semantics.
- DeepMemory.contextNotes filters secrets; MemorySearch.gather reads notes and RecallNativeTool returns the fenced notes snapshot. Review consistent privacy policy across normal/explicit retrieval, facts, summaries, projects, sources, provider-bound context, logs and backups. Preserve accepted C3 typed outcomes/provenance and conflict completeness for eligible records.
- TemporaryChat has a restricted tool allowlist, memory-only SourceLedger; ChatTurn omits permanent memory and afterTurn in temporary mode. Validate no persistent side effect across lifecycle, background work, diagnostics, backup, recreation and subsequent normal recall; preserve existing allowed temporary functionality.
- Use StoreCatalog and existing MemoryRestoreAccess/stableLocalMemory; coordinate shared mutation/approval integration with Dot; no second store, authority or restore lock.

These are static source observations and targeted validation boundaries, not newly executed C4 failures or a full approved requirements matrix. Historical C4 sub-requirements, consent semantics and exclusions not explicitly supplied remain to be recovered from original approved instructions; do not invent or silently resolve contradictions. Preserve original mandatory acceptance criteria, test exact candidate JVM/API34/API35, and defer physical/live/integration certification to applicable gates. No production or implementation branch changes made in this review.
