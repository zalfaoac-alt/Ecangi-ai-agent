# EAGLE D2 — Independent Android operation trace and recovery checkpoint

Exact tested SHA `d15849ec81b1b36189438a697ac43ac39b4a2001`, Git tree `1c09fa6294323ec23911544858e7c6329ab7d184`. The original independently reviewed arithmetic and AUD-01 JVM checkpoints are preserved. The branch containing this document is not the tested commit.

| Evidence | Exact run and original archive | Verified SHA-256 |
|---|---|---|
| Android 14 / API 34, 1/1 PASS, no skip | [48121794664 / 16195327901](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48121794664/artifacts/16195327901) | `c9d352a0e739ecea128222dadfd6a667966d3c91577badc41da74ebd0316b539` |
| Android 15 / API 35, 1/1 PASS, no skip | [48121794664 / 16196896078](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48121794664/artifacts/16196896078) | `23200257c0479378efb654620b9c77c590e0580005faff43176ca70676eb06de` |
| JVM: 1,461 PASS, 0 failed/errors, 1 declared live-provider skip | [48121794938 / 16195472142](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48121794938/artifacts/16195472142) | `b5f2c13d36dd762158fb7753c051cac9fa5fe55ec8c9705dc1887de2efd3cb12` |

Original ZIP digests, CRC, identity manifests and JUnit records were checked. Both original Android snapshots show the actual `17 + 21 = 38` beneath an identical original/plan title “Multiply 17 by 21,” with raw receipt 38 and the owner-goal confirmation not performed. The RED [48118283957](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48118283957) found the equation absent after the raw result was visible. The intermediate run [48120547168](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48120547168) had PASS instrumentation but failed workflow shells because separate invocations did not share an exit variable; the latest workflow preserves the original instrumentation status correctly. Scope: arithmetic operation rendering, not every tool or physical phone.

The same exact JVM candidate passed **3/3** arithmetic presentation tests and **2/2** D2ProcessDeathRecoveryTest cases. A real child JVM halted after forcing a synthetic local effect but before storing a receipt; parent found the effect once and moved the task to OUTCOME_UNKNOWN rather than replay, then exercised owner reconciliation. A concurrent coroutine and stale receipt did not override that state. This does **not** simulate Android OS process death, real external effects, or validate two OS workers racing Android storage.

- [Android production note](https://github.com/zalfaoac-alt/Ecangi-ai-agent/blob/d15849ec81b1b36189438a697ac43ac39b4a2001/docs/gpt-audit/D2-AUD-01-ANDROID-OPERATION-TRACE.md)
- [JVM recovery trace](https://github.com/zalfaoac-alt/Ecangi-ai-agent/blob/d15849ec81b1b36189438a697ac43ac39b4a2001/docs/gpt-audit/D2-AUD-04-PROCESS-RECOVERY-EVIDENCE.md)

**Request to GPT:** independently verify the exact XML, screenshot and artifact identities; check that the equation is derived from persisted dispatched arguments and matching verified receipt, not the planner title; review process isolation and durable no-replay assertions. Report a scoped verdict, list untested scenarios, and preserve C5’s full receipt separately. No branch integration, signing, APK publication, Realme acceptance, or D2 closure is requested. Release NO-GO.
