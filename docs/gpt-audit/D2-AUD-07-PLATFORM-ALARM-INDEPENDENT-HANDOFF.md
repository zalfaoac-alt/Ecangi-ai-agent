# D2-AUD-07 — real Android platform alarm / independent review

**D2 OPEN; RELEASE NO-GO.** Documentation only. Tested diagnostic SHA `826cc48b41de583382369b7dd81b0584b1fdb2f0`, tree `6a3d29de6c1dbaed66d510bf34a813d8e2f9f698`; previous diagnostic `98fe6c38beb6ff3e877306d62f153731246d61b7`. [Exact diff](https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/98fe6c38beb6ff3e877306d62f153731246d61b7...826cc48b41de583382369b7dd81b0584b1fdb2f0) modifies only the existing Android test and evidence runner, not production code. Do not combine separate JVM and Android SHAs as consolidated acceptance.

`D2ScheduleNotificationAcceptanceTest.systemAlarmPostsAtOrAfterTheRequestedMinuteAndSkipsCancelledAlarm` uses production `ScheduledWorker.plan` to schedule two synthetic one-time reminders via Android AlarmManager, then cancels one in both the store and platform. The test never calls or sends the receiver. It reads Android NotificationManager post time and text, reopens the durable store to confirm completion, and checks no notification/no record change for the cancelled fixture. The prior direct-receiver test remains as a separate control.

## Original GitHub Actions evidence
[Run 48148302624](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48148302624), attempt 1. Both archived SHA-256 digests, ZIP CRCs, embedded checkout identity, JUnit, and measured timestamps verified.

| Platform | Result | Requested clock ms | Notification clock ms | Delta | Exact-alarm access |
|---|---:|---:|---:|---:|---|
| API 34 | 2/2, 0 failed/errors/skips | 1796760360000 | 1796760360028 | +28 ms | yes |
| API 35 | 2/2, 0 failed/errors/skips | 1796760300000 | 1796760300010 | +10 ms | yes |

- API 34 [job 147768212059](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48148302624/job/147768212059), [artifact 16210363020](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48148302624/artifacts/16210363020), SHA-256 `8bccdeba21e71b560775ca5b003a3bfb3dedf1bc6ba1882a0c44484c68176e0a`.
- API 35 [job 147768212570](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48148302624/job/147768212570), [artifact 16210167931](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48148302624/artifacts/16210167931), SHA-256 `bbeae8be3a9393fc30c459ba5da8c4d5de1705a2cdb280e84695b9628abf4323`.

## Scope and review request
Independently verify the archives and absence of direct receiver invocation in the new test. These are individual observations on running emulators that allowed exact alarms and notifications. Inexact alarms, denied notification permission, Doze, cold/force-stopped process behavior, reboot, and handoff to Realme are not tested here. No generic delivery SLA, D2 closure, merge, signing or publication.
