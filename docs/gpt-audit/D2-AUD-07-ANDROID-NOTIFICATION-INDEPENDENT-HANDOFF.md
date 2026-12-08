# D2-AUD-07 — Android notification receiver / independent review

**D2 OPEN. RELEASE NO-GO.** Documentation-only. Tested diagnostic source `98fe6c38beb6ff3e877306d62f153731246d61b7`, Git tree `356b19de68c3ffe840152aa93e5dbd24bd40b127`. Parent `9248e10c0ac181f5cc4ebedd3ad8a4cbcbc4fe86` has identical production source; [exact diff](https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/9248e10c0ac181f5cc4ebedd3ad8a4cbcbc4fe86...98fe6c38beb6ff3e877306d62f153731246d61b7) adds only instrumentation and its CI runner. The production JVM evidence is a separate run pinned to the parent; do not combine those runs as same-SHA consolidated acceptance.

## Fixture and assertions
`D2ScheduleNotificationAcceptanceTest.receiverPostsRealNotificationAndPersistsCompletionButNotForCancelledEntry` writes one enabled and one explicitly cancelled synthetic reminder, then directly calls the real app alarm receiver with two synthetic intents. The test checks the actual NotificationManager active notification and its text, durable post-delivery state, the cancelled reminder's unchanged record and absence of a cancelled notification. The OS notification permission is granted by the fixture. No external or live-provider actions were used.

## Original hosted evidence
[Run 48144705930](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48144705930) attempt 1; both jobs succeeded. Downloaded both original archives, matched GitHub SHA-256, verified ZIP CRC, embedded exact SHA/tree/run/attempt and read each JUnit result:
- API 34: **1/1 passed**, no failure/error/skip. [Job 147755441548](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48144705930/job/147755441548), [artifact 16207604122](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48144705930/artifacts/16207604122); SHA-256 `e8d4bf3bf5c8589c492db659990fbb2eb403c8b5c678f1046c763dd320faf24f`.
- API 35: **1/1 passed**, no failure/error/skip. [Job 147755440889](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48144705930/job/147755440889), [artifact 16206173988](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48144705930/artifacts/16206173988); SHA-256 `1aca6de78f34046a5b9c0fb49fd1df6b6c7eafb96d8866e2f37c5525bbb23e68`.

## Scope and review request
Independently inspect the test expectations and original artifacts, then give a scoped verdict. This proves posting through the Android service after receiver invocation, not OS AlarmManager registration and wakeup, clock/reboot delivery, notification under denied permission, or a notification visible/audible to the owner on Realme. Do not treat this as D2 closure or release approval. No merge, signing change or APK publication.
