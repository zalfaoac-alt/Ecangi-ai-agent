# EAG-014 store inventory (fix/partial-remediation-002-022-023)

Base: reviewed head 087b11a2 (unchanged). Source: grep of app/src/main for persistence primitives, plus MemoryBackup.autoBackup payload.

## A. Backed up today (encrypted, in MemoryBackup.autoBackup)
| Store | File / key | Code |
|---|---|---|
| Derived + confirmed facts | deepmemory/facts.json | DeepMemory.kt:76 |
| Session summaries | deepmemory/summaries.json | DeepMemory.kt:83 |
| Chat sessions | chat_sessions.json | ChatHistoryManager |
| Explicit memory notes | sovereign_memory.json | MemoryBackup.kt:35 |
| Projects | projects.json | ProjectStore (ProjectTools.kt:16) |

## B. Not backed up, data only, no external effect (candidates to add)
| Store | File / key | Code |
|---|---|---|
| Usage ledger | usage.json | UsageLedger |
| Source ledger | source_ledger.json | SourceLedger.kt:28 |
| Incidents | incidents.json | IncidentStore (DiagnosticsWorker area) |
| Tool failure history | tool-failures.json | Diagnostics / ToolFailureHistory; device- and build-local, excluded by design |
| Improvement log and decisions | improvement_log.json, improvement_decisions.json | ImprovementProposals |
| Installed agent modules | agent_modules.json | ModuleRegistry.kt:159 |
| Voice output, beep, avatar UI prefs | eagle_voice_output, eagle_beep, eagle_approved_avatar_ui | SharedPreferences |

## C. Not backed up by design: replay or external-effect state (EAG-014 note, EAG-020)
| Store | File / key | Reason |
|---|---|---|
| Task execution | execution/tasks.json, execution/goals.json | Restoring it could replay consequential steps (EAG-020) |
| Background tasks | background_tasks.json | Same replay risk |
| Research operation history | noBackupFilesDir/background-research/ | Sealed device-local replay journal; never portable |
| Schedules | schedules.json | Restoring could re-fire alarms or sends |
| Stop state | eagle_stop prefs and eagle_stop_guard.created (no-backup storage) | Must never be restored as "stop" or "running" |
| Predictive Intelligence authorization | predictive_authority and predictive-revoked.created (no-backup guard) | Device-local consent, periodic token and notification fingerprints never transfer; owner feedback remains in encrypted explicit memory |

## D. Never backed up: secrets and temporary data (EAG-015, EAG-016)
| Item | Reason |
|---|---|
| Device key | Sealed to this phone by Keystore; never exported |
| Model API keys (groq-key.enc, GroqKeyStore) | Secret |
| Temporary chat | Must not persist across reset |

## Next step (not done yet)
Add B to the encrypted payload with a restore path and a test that fails if any A/B store is missing from the payload. C stays excluded unless a replay-safe design is approved.
