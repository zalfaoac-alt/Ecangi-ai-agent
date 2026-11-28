# Deep Cognitive Memory — execution status

Branch: phase8/memory-architecture (base 8fd1f2b, architecture contract).
Baseline: b1c2aeb (phase8/work, includes merged PR #11 Phase 5A).
T4 candidate: eb28e93 (phase8-codex/understanding). Its E01 fix was made by a later commit (00277411) on top of 6d37694; E02/E03 added in be8f01c. T4 is integrated only after its independent acceptance.

## Status
- Verified: all three referenced SHAs exist; architecture contract exists on this branch.
- M0: STARTED. Inventory list below is file-level only. Classification is provisional until each file is read.
- M1–M5: not started.

## M0 inventory (provisional)
Existing memory-related components in the app (line counts from this branch):
- iaaa/deepmemory/: DeepMemory 207, FactStore 193, MemoryBackup 171, HybridRetriever 69, FactExtractor 68, SessionSummaries 70, TextIndex 50, LocalExtractor 85, MemoryCrypto 76, DeviceKey 66, SecureJson 92, SecretFilter 20, Sensitivity 14, LocalSummary 23.
- iaaa/: MemoryStore 55, SovereignMemory 119, SourceLedger 115, UsageLedger, MemoryProvider.
- iaaa/tools/MemoryTools.kt; iaaa/cognitive/ (TurnBrief, AnswerQuality, Arabizi, MemoryTurn on T4 branch).
- iaaa/execution/ExecutionStore.kt, GoalStore.kt (project/operational state).
- cleanv2/ChatHistoryManager.kt, components/MemoryScreen.kt, DeepMemoryScreen.kt, HistoryDialog.kt.
- Tests touching memory/cognition: 29 files.

Provisional classification (to confirm by reading):
- RETAIN: SecureJson, DeviceKey, MemoryCrypto (fail-closed storage, per AUD-001), SecretFilter, Sensitivity.
- EXTEND: FactStore, HybridRetriever, TextIndex, DeepMemory, SessionSummaries, SourceLedger, GoalStore.
- REPLACE candidates (decide after reading): MemoryStore, SovereignMemory.
- Not yet classified: ChatHistoryManager, MemoryBackup, LocalExtractor, FactExtractor.

## Blockers and decisions needed from owner
- Any new dependency (for example Room, or a local embedding model) needs owner approval before adding. Current plan: evaluate SQLite FTS first, which is already in the platform.
- Reference implementations (Letta, Mem0, Graphiti, GraphRAG) are studied for design only in M0; no code is copied from them without a license check and owner approval.

## Next
1. Read the files above and fill in the classification.
2. Write the reuse matrix (source, license, Android fit, cost, decision).
3. Record the M0 baseline test run on this branch.
