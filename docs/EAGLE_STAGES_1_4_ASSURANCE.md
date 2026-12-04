# EAGLE stages 1–4 assurance candidate

Base: 842aba68fd2dcaedc45fbdbecb0ed17ae28dbcdc (C05 tuning). No merge, provider live run, or
production signing is implied. Prior oracle results do not belong to this candidate.

- **Owner review:** chat and voice approvals use local, single-use scoped requests, expiry, and
  approval of the presented operation only. The voice notification is generic and may refuse;
  positive approval requires the full in-app review. Persisted tasks retain their own atomic
  step/arguments/attempt contract; no prior approval opens a new recipient or tool.
- **Task results:** a recognized check validates against the matching receipt; unsupported or
  contradictory checks do not prove results or authorize dependent steps. Old generic verified
  flags do not imply verification and never cause automatic replay.
- **Research:** for a persistent typed chat with a stable user-bubble identity, preserve authenticated
  encrypted checkpoints, report/extraction evidence and remote call debits. A user retry resumes
  the matching checkpoint only. Completed evidence is kept until its transcript is visibly saved
  and reopened. Expired payloads are reduced to sealed no-replay markers on ordinary chat access.
  Four bounded slots can temporarily conflict. Never create a checkpoint for temporary or attachment
  turns. No automatic web activity merely from listing or opening a chat.
- **Evidence:** recognize certain date/entity and explicit contradiction mismatches. This is not
  general semantic entailment or free-form goal verification.
- **Providers:** typed protocol/HTTP/transport outcomes, bounded retries and safe display without
  raw bodies, no credential retry, no silent alternate-provider transfer of required-tool requests.
  Limits are attempt/routing limits, not a guarantee of total billed tokens.
- **C05:** the pair of distinct inputs and fabricated model replies verifies planner/guard behavior
  and persistence suppression, not a new score on a live model.

Named Android acceptance is required on API 34 and 35, in addition to JVM and the package build.
Synthetic Android Keystore resume is not actual Realme C67 acceptance of lock screen, WhatsApp
or document providers.

Primary interfaces used: [Kotlin CompletableDeferred](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/-completable-deferred/),
[Android file publication](https://developer.android.com/reference/androidx/core/util/AtomicFile),
[DeepSeek HTTP errors](https://api-docs.deepseek.com/quick_start/error_codes),
[DeepSeek finish reasons](https://api-docs.deepseek.com/api/create-chat-completion/).
